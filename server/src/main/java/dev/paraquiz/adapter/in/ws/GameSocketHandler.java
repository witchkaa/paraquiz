package dev.paraquiz.adapter.in.ws;

import dev.paraquiz.adapter.in.ws.json.InboundFrame;
import dev.paraquiz.adapter.in.ws.json.InboundFrameParser;
import dev.paraquiz.application.port.in.CreatedRoom;
import dev.paraquiz.application.port.in.GameCommands;
import dev.paraquiz.application.port.in.JoinedPlayer;
import dev.paraquiz.application.port.in.RoomQueries;
import dev.paraquiz.application.port.out.RoomEventBus;
import dev.paraquiz.domain.ErrorCode;
import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.Result;
import dev.paraquiz.domain.Unit;
import java.net.InetSocketAddress;
import java.time.InstantSource;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The game protocol over a plain WebSocket at {@code /ws} (ADR-0010): envelopes, contract validation, rate limiting,
 * ping/pong and the binding of a socket to a host or player.
 *
 * <p>Nothing a client sends may close the socket through an exception: every frame ends in an ack, in silence (garbage
 * without an id) or in a deliberate close (oversized frame 1009, repeated flooding 1008).
 */
public final class GameSocketHandler extends TextWebSocketHandler {

    private static final System.Logger LOG = System.getLogger(GameSocketHandler.class.getName());
    private static final String FORWARDED_FOR = "X-Forwarded-For";

    private final GameCommands game;
    private final RoomQueries rooms;
    private final InboundFrameParser parser;
    private final JsonMapper mapper;
    private final InstantSource clock;
    private final WsSettings settings;
    private final Executor executor;
    private final ConnectionRegistry registry = new ConnectionRegistry();

    /**
     * @param executor runs the per-connection outboxes; a virtual-thread executor in production
     */
    public GameSocketHandler(
            GameCommands game,
            RoomQueries rooms,
            RoomEventBus events,
            InboundFrameParser parser,
            JsonMapper mapper,
            InstantSource clock,
            WsSettings settings,
            Executor executor) {
        this.game = Objects.requireNonNull(game, "game");
        this.rooms = Objects.requireNonNull(rooms, "rooms");
        this.parser = Objects.requireNonNull(parser, "parser");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.executor = Objects.requireNonNull(executor, "executor");
        events.subscribe(new RoomFanout(registry, clock));
    }

    // ---- lifecycle -------------------------------------------------------------------------------------------------

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        session.setTextMessageSizeLimit(settings.maxTextMessageBytes());
        WebSocketSession concurrent = new ConcurrentWebSocketSessionDecorator(
                session, (int) settings.sendTimeLimit().toMillis(), settings.sendBufferBytes());
        Connection connection = new Connection(concurrent, clientKey(session), settings, mapper, clock, executor);
        connection.onRemoved(registry::leaveCurrentRoom);
        registry.add(connection);
        connection.sendPing(clock.millis());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        if (status.getCode() != CloseStatus.NORMAL.getCode() && status.getCode() != CloseStatus.GOING_AWAY.getCode()) {
            LOG.log(System.Logger.Level.WARNING, "socket " + session.getId() + " closed: " + status);
        }
        Connection connection = registry.get(session.getId());
        if (connection == null) {
            return;
        }
        registry.remove(connection);
        connection.binding().ifPresent(binding -> markDisconnected(binding, connection.epoch(), connection));
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        LOG.log(System.Logger.Level.WARNING, "transport error on " + session.getId() + ": " + exception);
    }

    /** {@code sys:ping} with the server time; the echo in {@code sys:pong} gives the RTT (ADR-0012). */
    @Scheduled(fixedRateString = "${paraquiz.ws.ping-interval-ms:2000}")
    public void pingAll() {
        long now = clock.millis();
        for (Connection connection : registry.all()) {
            connection.sendPing(now);
        }
    }

    // ---- inbound ---------------------------------------------------------------------------------------------------

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        Connection connection = registry.get(session.getId());
        if (connection == null) {
            return;
        }
        if (message.getPayloadLength() > settings.maxTextMessageBytes()) {
            connection.close(CloseStatus.TOO_BIG_TO_PROCESS);
            return;
        }
        String text = message.getPayload();
        if (!connection.admit()) {
            if (connection.consecutiveViolations() >= settings.maxConsecutiveViolations()) {
                connection.close(CloseStatus.POLICY_VIOLATION);
            } else {
                parser.idOf(text).ifPresent(id -> ack(connection, id, new Outbound.Error(ErrorCode.RATE_LIMITED)));
            }
            return;
        }
        switch (parser.parse(text)) {
            case InboundFrame.Pong(long t) -> connection.onPong(t);
            case InboundFrame.Rejected(Optional<Long> id, String reason) ->
                    id.ifPresent(i -> ack(connection, i, new Outbound.Error(ErrorCode.INVALID_PAYLOAD, reason)));
            case InboundFrame.Command command -> {
                try {
                    dispatch(connection, command);
                } catch (UnreadablePayload unreadable) {
                    // a client error, not ours: no stack trace, or one socket could flood the log (review R12)
                    LOG.log(System.Logger.Level.DEBUG, "unreadable " + command.type() + " payload");
                    ack(connection, command.id(), new Outbound.Error(ErrorCode.INVALID_PAYLOAD, "unreadable payload"));
                } catch (RuntimeException failure) {
                    LOG.log(System.Logger.Level.ERROR, "command " + command.type() + " failed", failure);
                    ack(connection, command.id(), new Outbound.Error(ErrorCode.INTERNAL));
                }
            }
        }
    }

    /**
     * The protocol is text only. The default handler closes the socket on a binary frame (1003); a stray frame must not
     * cost a player their connection, so it is rate limited like any frame and otherwise ignored.
     */
    @Override
    protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
        Connection connection = registry.get(session.getId());
        if (connection != null && !connection.admit()
                && connection.consecutiveViolations() >= settings.maxConsecutiveViolations()) {
            connection.close(CloseStatus.POLICY_VIOLATION);
        }
    }

    private void dispatch(Connection connection, InboundFrame.Command command) {
        long id = command.id();
        JsonNode payload = command.payload();
        switch (command.type()) {
            case "host:create" -> {
                var p = read(payload, Payloads.HostCreate.class);
                Result<CreatedRoom> created = game.createRoom(p.quizId());
                ifOk(connection, id, created, room -> bind(
                        connection,
                        id,
                        c -> c.bind(new Binding.Host(room.pin())),
                        room.pin(),
                        new Outbound.PinOk(room.pin(), room.hostToken())));
            }
            case "host:resume" -> {
                var p = read(payload, Payloads.HostAuth.class);
                ifOk(connection, id, game.resumeHost(p.pin(), p.hostToken()), ok -> bind(
                        connection, id, c -> c.bind(new Binding.Host(p.pin())), p.pin(), Outbound.Ok.INSTANCE));
            }
            case "host:start" -> {
                var p = read(payload, Payloads.HostAuth.class);
                ackUnit(connection, id, game.start(p.pin(), p.hostToken()));
            }
            case "host:next" -> {
                var p = read(payload, Payloads.HostNext.class);
                Phase expected = Payloads.phase(p.expectedPhase()).orElseThrow(UnreadablePayload::new);
                ackUnit(connection, id, game.next(p.pin(), p.hostToken(), expected, p.expectedQuestionIndex()));
            }
            case "host:kick" -> {
                var p = read(payload, Payloads.HostKick.class);
                ackUnit(connection, id, game.kick(p.pin(), p.hostToken(), p.playerId()));
            }
            case "player:join" -> {
                var p = read(payload, Payloads.PlayerJoin.class);
                Result<JoinedPlayer> joined = game.join(p.pin(), p.nickname(), connection.clientKey());
                ifOk(connection, id, joined, player -> bind(
                        connection,
                        id,
                        c -> c.bind(new Binding.Player(p.pin(), player.playerId()), player.epoch(), player.version()),
                        p.pin(),
                        new Outbound.JoinOk(player.playerId(), player.sessionToken())));
            }
            case "player:rejoin" -> {
                var p = read(payload, Payloads.PlayerRejoin.class);
                ifOk(connection, id, game.rejoin(p.pin(), p.sessionToken()), player -> bind(
                        connection,
                        id,
                        c -> c.bind(new Binding.Player(p.pin(), player.playerId()), player.epoch(), player.version()),
                        p.pin(),
                        new Outbound.RejoinOk(player.playerId())));
            }
            case "player:answer" -> {
                var p = read(payload, Payloads.PlayerAnswer.class);
                Optional<Binding.Player> player = connection.binding()
                        .filter(Binding.Player.class::isInstance)
                        .map(Binding.Player.class::cast)
                        .filter(b -> b.pin().equals(p.pin()));
                if (player.isEmpty()) {
                    ack(connection, id, new Outbound.Error(ErrorCode.NOT_AUTHORIZED));
                    return;
                }
                ackUnit(connection, id, game.answer(
                        p.pin(),
                        player.get().playerId(),
                        p.questionIndex(),
                        p.choiceIndex(),
                        connection.compensationFor(p.questionIndex())));
            }
            default -> ack(connection, id, new Outbound.Error(ErrorCode.INVALID_PAYLOAD, "unknown type"));
        }
    }

    // ---- binding ---------------------------------------------------------------------------------------------------

    /**
     * Order matters: bind (resets what was sent), ack, THEN subscribe to the room and push the current state, so the
     * client always sees the ack before the first state of its new role.
     */
    private void bind(Connection connection, long id, Consumer<Connection> binder, String pin, Object okResult) {
        Optional<Binding> previous = connection.binding();
        long previousEpoch = connection.epoch();
        registry.leaveCurrentRoom(connection);
        binder.accept(connection);
        Optional<Binding> binding = connection.binding();
        ack(connection, id, okResult);
        registry.joinRoom(pin, connection);
        previous.filter(old -> !binding.equals(Optional.of(old)))
                .ifPresent(old -> markDisconnected(old, previousEpoch, connection));
        executor.execute(() -> rooms.findRoom(pin)
                .ifPresent(snapshot -> connection.offerState(new RoomProjection(snapshot, clock))));
    }

    private void markDisconnected(Binding binding, long epoch, Connection connection) {
        if (binding instanceof Binding.Player player && !registry.hasOtherConnection(player, connection)) {
            Result<Unit> result = game.setConnected(player.pin(), player.playerId(), false, epoch);
            result.error().ifPresent(code ->
                    LOG.log(System.Logger.Level.DEBUG, "setConnected(false) for " + player + ": " + code));
        }
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------

    private <T> T read(JsonNode payload, Class<T> type) {
        return Payloads.read(mapper, payload, type).orElseThrow(UnreadablePayload::new);
    }

    /** A payload that passed the schema but does not map to its record; answered with INVALID_PAYLOAD. */
    private static final class UnreadablePayload extends RuntimeException {
        @java.io.Serial
        private static final long serialVersionUID = 1L;

        UnreadablePayload() {
            super(null, null, false, false);
        }
    }

    private <T> void ifOk(Connection connection, long id, Result<T> result, Consumer<T> onOk) {
        switch (result) {
            case Result.Ok<T>(T value) -> onOk.accept(value);
            case Result.Err<T>(ErrorCode code) -> ack(connection, id, new Outbound.Error(code));
        }
    }

    private void ackUnit(Connection connection, long id, Result<Unit> result) {
        ifOk(connection, id, result, ok -> ack(connection, id, Outbound.Ok.INSTANCE));
    }

    private static void ack(Connection connection, long id, Object result) {
        connection.send(new Outbound.Ack(id, result));
    }

    /** First {@code X-Forwarded-For} entry (set by nginx), else the peer address: the key of the join rate limit. */
    static String clientKey(WebSocketSession session) {
        String forwarded = session.getHandshakeHeaders().getFirst(FORWARDED_FOR);
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",", 2)[0].strip();
        }
        InetSocketAddress remote = session.getRemoteAddress();
        if (remote == null) {
            return "unknown";
        }
        return remote.getAddress() != null ? remote.getAddress().getHostAddress() : remote.getHostString();
    }
}
