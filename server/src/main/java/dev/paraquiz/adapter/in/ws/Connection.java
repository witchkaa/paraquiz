package dev.paraquiz.adapter.in.ws;

import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.game.LatencyCompensation;
import dev.paraquiz.domain.game.RttWindow;
import dev.paraquiz.domain.view.PlayerQuestion;
import dev.paraquiz.domain.view.PlayerView;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

/**
 * Everything this instance knows about one WebSocket: who it is bound to, its rate limit, its RTT samples and what it
 * has been sent.
 *
 * <p>Threading: frames are written only from {@link #outbox} (one task at a time, in order). The fields marked
 * "handler thread" are touched only while Tomcat delivers this session's frames, which it does sequentially.
 */
final class Connection {

    private static final System.Logger LOG = System.getLogger(Connection.class.getName());

    /** How many unanswered pings are remembered; at the 2 s ping interval that is 20 s. */
    static final int MAX_OUTSTANDING_PINGS = 10;

    private final WebSocketSession session;
    private final String clientKey;
    private final JsonMapper mapper;
    private final InstantSource clock;
    private final SerialExecutor outbox;

    // handler thread
    private final TokenBucket bucket;
    private int consecutiveViolations;

    /** Guards {@link #outstandingPings} as well. */
    private final RttWindow rtt;
    /** Ping times sent and not answered yet, oldest first; at most {@link #MAX_OUTSTANDING_PINGS}. */
    private final Deque<Long> outstandingPings = new ArrayDeque<>();
    private volatile Binding binding;

    // outbox thread
    private long lastVersionSent = -1;
    /** What the player's screen shows now, without the clock field; see {@link #samePlayerScreen}. */
    private PlayerView lastPlayerViewSent;
    private final AtomicReference<RoomProjection> pendingState = new AtomicReference<>();

    /** When this connection was first sent the running question (ADR-0012 {@code sentAt}). */
    private volatile QuestionDelivery delivery;

    record QuestionDelivery(int questionIndex, long startedAtMs, Instant sentAt) {}

    Connection(
            WebSocketSession session,
            String clientKey,
            WsSettings settings,
            JsonMapper mapper,
            InstantSource clock,
            Executor executor) {
        this.session = Objects.requireNonNull(session, "session");
        this.clientKey = Objects.requireNonNull(clientKey, "clientKey");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.outbox = new SerialExecutor(executor);
        this.bucket = new TokenBucket(settings.messagesPerSecond(), settings.messageBurst(), clock.instant());
        this.rtt = new RttWindow(settings.rttWindow());
    }

    String id() {
        return session.getId();
    }

    String clientKey() {
        return clientKey;
    }

    Optional<Binding> binding() {
        return Optional.ofNullable(binding);
    }

    boolean isOpen() {
        return session.isOpen();
    }

    // ---- rate limit (handler thread) -----------------------------------------------------------------------------

    /** @return true if the frame may be processed; otherwise counts a consecutive violation */
    boolean admit() {
        if (bucket.tryAcquire(clock.instant())) {
            consecutiveViolations = 0;
            return true;
        }
        consecutiveViolations++;
        return false;
    }

    int consecutiveViolations() {
        return consecutiveViolations;
    }

    // ---- latency (NFR-10, ADR-0012) ------------------------------------------------------------------------------

    /**
     * Sends {@code sys:ping} with the server time {@code t} and remembers {@code t} as outstanding, so that only a pong
     * for a ping this server really sent can become an RTT sample (review R2).
     */
    void sendPing(long t) {
        synchronized (rtt) {
            if (outstandingPings.size() == MAX_OUTSTANDING_PINGS) {
                outstandingPings.removeFirst();
            }
            outstandingPings.addLast(t);
        }
        send(Outbound.ping(t));
    }

    /**
     * Records a {@code sys:pong} echoing the ping time {@code t}, once, and only if {@code t} is one of the last
     * {@value #MAX_OUTSTANDING_PINGS} pings sent and not yet answered. Anything else (a made-up {@code t}, a replay,
     * a ping that has already left the window) is ignored: before this check a client could claim any RTT and buy the
     * maximum latency compensation without waiting for anything (ADR-0012, "Виправлено після рев'ю").
     *
     * @return true if the pong became a sample
     */
    boolean onPong(long t) {
        synchronized (rtt) {
            if (!outstandingPings.remove(t)) {
                return false;
            }
            rtt.add(Duration.ofMillis(clock.millis() - t));
            return true;
        }
    }

    Duration minRtt() {
        synchronized (rtt) {
            return rtt.min();
        }
    }

    /** {@code compensation(sentAt - startedAt, minRtt)} for an answer to {@code questionIndex}. */
    Duration compensationFor(int questionIndex) {
        QuestionDelivery sent = delivery;
        Duration fanoutDelay = sent != null && sent.questionIndex() == questionIndex
                ? Duration.between(Instant.ofEpochMilli(sent.startedAtMs()), sent.sentAt())
                : Duration.ZERO;
        return LatencyCompensation.compensation(fanoutDelay, minRtt());
    }

    // ---- binding ---------------------------------------------------------------------------------------------------

    /** Binds to a host or player; what was sent for the previous binding no longer counts. */
    void bind(Binding newBinding) {
        binding = Objects.requireNonNull(newBinding, "newBinding");
        outbox.execute(() -> {
            lastVersionSent = -1;
            lastPlayerViewSent = null;
            delivery = null;
        });
    }

    void unbind() {
        binding = null;
    }

    // ---- outbound --------------------------------------------------------------------------------------------------

    /** Queues a frame; frames of one connection leave in the order they were queued. */
    void send(Object frame) {
        outbox.execute(() -> write(frame));
    }

    /**
     * Offers a new room state. Only the newest pending state is projected (a slow client skips intermediate
     * snapshots instead of queueing all of them), and states older than what was already sent are dropped: with
     * several publishers (Redis pub/sub, failover) events of one room can arrive out of order.
     */
    void offerState(RoomProjection projection) {
        pendingState.accumulateAndGet(projection, Connection::newer);
        outbox.execute(this::flushState);
    }

    void close(CloseStatus status) {
        outbox.execute(() -> {
            try {
                session.close(status);
            } catch (IOException | RuntimeException e) {
                LOG.log(System.Logger.Level.DEBUG, "close failed", e);
            }
        });
    }

    private static RoomProjection newer(RoomProjection pending, RoomProjection offered) {
        if (pending == null || !pending.pin().equals(offered.pin())) {
            return offered;
        }
        return offered.version() > pending.version() ? offered : pending;
    }

    private void flushState() {
        RoomProjection projection = pendingState.getAndSet(null);
        Binding current = binding;
        if (projection == null || current == null || !current.pin().equals(projection.pin())) {
            return;
        }
        if (projection.version() <= lastVersionSent) {
            return;
        }
        switch (current) {
            case Binding.Host host -> write(Outbound.hostState(projection.hostView()));
            case Binding.Player player -> {
                Optional<PlayerView> view = projection.playerView(player.playerId());
                if (view.isEmpty()) {
                    return;
                }
                if (!samePlayerScreen(lastPlayerViewSent, view.get())) {
                    write(Outbound.playerState(view.get()));
                    lastPlayerViewSent = view.get();
                    rememberDelivery(view.get());
                }
            }
        }
        lastVersionSent = projection.version();
    }

    /**
     * True when re-sending would not change anything on the player's phone.
     *
     * <p>Why: every answer in a room bumps the room version, and the first version of this adapter pushed a fresh
     * {@code player:state} to EVERY player for EVERY answer, although during a question only the answering player's own
     * view changes (ADR-0004 already said so). With 1000 players that was ~1.4 M frames per game and p95 answer ack of
     * 228 ms. {@code serverNow} is ignored (it changes every millisecond and is only used for clock-skew correction);
     * {@code totalPlayers} is ignored in the lobby, where the phone does not show it, so N joins no longer cost N² frames.
     */
    static boolean samePlayerScreen(PlayerView previous, PlayerView next) {
        if (previous == null) {
            return false;
        }
        int total = next.phase() == Phase.LOBBY ? previous.totalPlayers() : next.totalPlayers();
        PlayerView normalised = new PlayerView(next.role(), next.pin(), next.phase(), next.quizTitle(),
                previous.serverNow(), next.playerId(), next.nickname(), next.score(), next.rank(), total,
                next.questionIndex(), next.totalQuestions(), next.question(), next.myAnswer(), next.lastResult());
        return normalised.equals(previous);
    }

    private void rememberDelivery(PlayerView view) {
        PlayerQuestion question = view.question();
        if (view.phase() != Phase.QUESTION || question == null) {
            return;
        }
        QuestionDelivery sent = delivery;
        if (sent == null || sent.questionIndex() != view.questionIndex() || sent.startedAtMs() != question.startedAt()) {
            delivery = new QuestionDelivery(view.questionIndex(), question.startedAt(), clock.instant());
        }
    }

    private void write(Object frame) {
        if (!session.isOpen()) {
            return;
        }
        try {
            session.sendMessage(new TextMessage(mapper.writeValueAsString(frame)));
        } catch (IOException | RuntimeException e) {
            // a slow or dead client (send time / buffer limit exceeded): the decorator closes the session
            LOG.log(System.Logger.Level.WARNING, "send to " + session.getId() + " failed: " + e);
        }
    }
}
