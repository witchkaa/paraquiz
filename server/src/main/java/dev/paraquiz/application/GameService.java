package dev.paraquiz.application;

import dev.paraquiz.application.port.in.CreatedRoom;
import dev.paraquiz.application.port.in.GameCommands;
import dev.paraquiz.application.port.in.JoinedPlayer;
import dev.paraquiz.application.port.in.RejoinedPlayer;
import dev.paraquiz.application.port.in.RoomQueries;
import dev.paraquiz.application.port.out.PlayerSession;
import dev.paraquiz.application.port.out.QuizRepository;
import dev.paraquiz.application.port.out.RemovalReason;
import dev.paraquiz.application.port.out.RoomBusyException;
import dev.paraquiz.application.port.out.RoomEvent;
import dev.paraquiz.domain.ErrorCode;
import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.Result;
import dev.paraquiz.domain.Unit;
import dev.paraquiz.domain.game.GameRoom;
import dev.paraquiz.domain.game.GameRoomSnapshot;
import dev.paraquiz.domain.quiz.Quiz;
import java.time.Duration;
import java.time.InstantSource;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/**
 * The game use cases on top of stateless instances (ADR-0011).
 *
 * <p>Every mutation follows one recipe: {@code lock(pin) -> load -> GameRoom.restore -> domain command -> if the
 * version changed: save, reschedule or cancel the round deadline, publish RoomChanged -> unlock}. The event is published
 * inside the lock so that listeners observe the changes of one room in version order.
 *
 * <p>Authorization (host token) is checked before taking the lock: it does not touch the room state, and refusing an
 * attacker early keeps the lock free for real commands.
 */
public final class GameService implements GameCommands, RoomQueries {

    private static final int PIN_SPACE = 1_000_000;
    private static final int MAX_PIN_ATTEMPTS = 1_000;

    /**
     * Room creation shares the per-client limiter of joins under its own key (review R4): every room is a snapshot in
     * memory or Redis, so an unlimited {@code host:create} could exhaust both.
     */
    static final String ROOM_CREATION_PREFIX = "create-room:";

    private final QuizRepository quizzes;
    private final RoomInfrastructure rooms;
    private final InstantSource clock;
    private final RandomGenerator random;
    private final Supplier<String> idGenerator;
    private final int maxPlayersPerRoom;
    private final HostKey hostKey;

    /**
     * @param random source of PINs; a {@link java.security.SecureRandom} in production so PINs are unpredictable
     * @param idGenerator player ids
     * @param maxPlayersPerRoom lobby capacity of new rooms
     */
    public GameService(
            QuizRepository quizzes,
            RoomInfrastructure rooms,
            InstantSource clock,
            RandomGenerator random,
            Supplier<String> idGenerator,
            int maxPlayersPerRoom) {
        this(quizzes, rooms, clock, random, idGenerator, maxPlayersPerRoom, HostKey.disabled());
    }

    /** @param hostKey required by {@link #createRoom} when enabled (ADR-0017) */
    public GameService(
            QuizRepository quizzes,
            RoomInfrastructure rooms,
            InstantSource clock,
            RandomGenerator random,
            Supplier<String> idGenerator,
            int maxPlayersPerRoom,
            HostKey hostKey) {
        this.hostKey = Objects.requireNonNull(hostKey, "hostKey");
        this.quizzes = Objects.requireNonNull(quizzes, "quizzes");
        this.rooms = Objects.requireNonNull(rooms, "rooms");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.random = Objects.requireNonNull(random, "random");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
        if (maxPlayersPerRoom < 1) {
            throw new IllegalArgumentException("maxPlayersPerRoom must be >= 1");
        }
        this.maxPlayersPerRoom = maxPlayersPerRoom;
    }

    @Override
    public Result<CreatedRoom> createRoom(String quizId, Optional<String> presentedHostKey, String clientKey) {
        // counted before the key check, so guessing the key is rate limited too (review R4)
        if (!rooms.joinLimiter().tryAcquire(ROOM_CREATION_PREFIX + clientKey)) {
            return Result.err(ErrorCode.RATE_LIMITED);
        }
        if (!hostKey.admits(presentedHostKey)) {
            return Result.err(ErrorCode.NOT_AUTHORIZED);
        }
        Optional<Quiz> quiz = quizzes.findById(quizId);
        if (quiz.isEmpty()) {
            return Result.err(ErrorCode.QUIZ_NOT_FOUND);
        }
        try {
            for (int attempt = 0; attempt < MAX_PIN_ATTEMPTS; attempt++) {
                String pin = "%06d".formatted(random.nextInt(PIN_SPACE));
                Optional<GameRoomSnapshot> created = rooms.lock().withLock(pin, () -> createIfFree(pin, quiz.get()));
                if (created.isPresent()) {
                    String hostToken = rooms.tokens().issueHostToken(pin);
                    return Result.ok(new CreatedRoom(pin, hostToken));
                }
            }
            return Result.err(ErrorCode.INTERNAL);
        } catch (RoomBusyException busy) {
            return Result.err(ErrorCode.ROOM_BUSY);
        }
    }

    /** Under the PIN's lock, so two instances cannot claim the same PIN between {@code exists} and {@code save}. */
    private Optional<GameRoomSnapshot> createIfFree(String pin, Quiz quiz) {
        if (rooms.store().exists(pin)) {
            return Optional.empty();
        }
        GameRoom room = GameRoom.create(pin, quiz, clock, idGenerator, maxPlayersPerRoom);
        GameRoomSnapshot snapshot = room.snapshot();
        rooms.store().save(snapshot);
        rooms.events().publish(new RoomEvent.RoomChanged(pin, snapshot));
        return Optional.of(snapshot);
    }

    @Override
    public Result<Unit> resumeHost(String pin, String hostToken) {
        return authorizeHost(pin, hostToken);
    }

    @Override
    public Result<Unit> start(String pin, String hostToken) {
        return asHost(pin, hostToken, GameRoom::start);
    }

    @Override
    public Result<Unit> next(String pin, String hostToken, Phase expectedPhase, int expectedQuestionIndex) {
        return asHost(pin, hostToken, room -> room.next(expectedPhase, expectedQuestionIndex));
    }

    @Override
    public Result<Unit> kick(String pin, String hostToken, String playerId) {
        return asHost(pin, hostToken, room -> {
            Result<Unit> kicked = room.kick(playerId);
            if (kicked.isOk()) {
                // inside the lock, before RoomChanged, so the kicked connection is detached before anyone sees the list
                rooms.tokens().revokePlayer(pin, playerId);
                rooms.events().publish(new RoomEvent.PlayerRemoved(pin, playerId, RemovalReason.KICKED));
            }
            return kicked;
        });
    }

    @Override
    public Result<JoinedPlayer> join(String pin, String nickname, String clientKey) {
        if (!rooms.joinLimiter().tryAcquire(clientKey)) {
            return Result.err(ErrorCode.RATE_LIMITED);
        }
        return mutate(pin, room -> switch (room.join(nickname)) {
            case Result.Ok<String>(String playerId) -> Result.ok(new JoinedPlayer(
                    playerId,
                    rooms.tokens().issueSession(pin, playerId),
                    room.epochOf(playerId).orElseThrow(),
                    room.version()));
            case Result.Err<String>(ErrorCode code) -> Result.err(code);
        });
    }

    @Override
    public Result<RejoinedPlayer> rejoin(String pin, String sessionToken) {
        Optional<PlayerSession> session = rooms.tokens().resolveSession(sessionToken);
        if (session.isEmpty() || !session.get().pin().equals(pin)) {
            return Result.err(ErrorCode.NOT_AUTHORIZED);
        }
        String playerId = session.get().playerId();
        return mutate(pin, room -> {
            OptionalLong epoch = room.reconnect(playerId);
            return epoch.isPresent()
                    ? Result.ok(new RejoinedPlayer(playerId, epoch.getAsLong(), room.version()))
                    : Result.err(ErrorCode.NOT_AUTHORIZED);
        });
    }

    @Override
    public Result<Unit> answer(
            String pin, String playerId, int questionIndex, int choiceIndex, Duration compensation) {
        return mutate(pin, room -> room.answer(playerId, questionIndex, choiceIndex, compensation));
    }

    @Override
    public Result<Unit> setConnected(String pin, String playerId, boolean connected, long epoch) {
        return mutate(pin, room -> {
            if (!room.hasPlayer(playerId)) {
                return Result.err(ErrorCode.INVALID_PAYLOAD);
            }
            room.setConnected(playerId, connected, epoch);
            return Result.ok();
        });
    }

    @Override
    public Result<Unit> onDeadline(String pin) {
        return mutate(pin, room -> {
            if (!room.tick()) {
                // fired early (clock skew between instances) or the round already ended: make sure the real deadline,
                // if any, is still scheduled; a no-op tick does not change the version, so mutate() will not do it
                room.roundDeadline().ifPresent(deadline -> rooms.deadlines().schedule(pin, deadline));
            }
            return Result.ok();
        });
    }

    /** A plain read, without the lock: a snapshot is an immutable value saved atomically. */
    @Override
    public Optional<GameRoomSnapshot> findRoom(String pin) {
        return rooms.store().load(pin);
    }

    // ---- recipe -------------------------------------------------------------------------------------------------------

    /**
     * One answer for "no such room" and "wrong token": distinguishing them let anyone probe which PINs are live through
     * {@code host:resume}, outside the join rate limit (review R3). A host token exists only for a created room, so a
     * matching token implies the room existed; if it has expired since, the command itself reports ROOM_NOT_FOUND.
     */
    private Result<Unit> authorizeHost(String pin, String hostToken) {
        return rooms.tokens().isHost(pin, hostToken) ? Result.ok() : Result.err(ErrorCode.NOT_AUTHORIZED);
    }

    private Result<Unit> asHost(String pin, String hostToken, Function<GameRoom, Result<Unit>> command) {
        Result<Unit> authorized = authorizeHost(pin, hostToken);
        return authorized.isOk() ? mutate(pin, command) : authorized;
    }

    /** lock -> load -> restore -> command -> persist if changed. */
    private <T> Result<T> mutate(String pin, Function<GameRoom, Result<T>> command) {
        try {
            return rooms.lock().withLock(pin, () -> {
                Optional<GameRoomSnapshot> stored = rooms.store().load(pin);
                if (stored.isEmpty()) {
                    return Result.err(ErrorCode.ROOM_NOT_FOUND);
                }
                GameRoom room = GameRoom.restore(stored.get(), clock, idGenerator);
                long before = room.version();
                Result<T> result = command.apply(room);
                if (room.version() != before) {
                    persist(room);
                }
                return result;
            });
        } catch (RoomBusyException busy) {
            // retryable, unlike INTERNAL: a join that queued behind a burst must not strand the player (review R5)
            return Result.err(ErrorCode.ROOM_BUSY);
        }
    }

    private void persist(GameRoom room) {
        GameRoomSnapshot snapshot = room.snapshot();
        rooms.store().save(snapshot);
        room.roundDeadline()
                .ifPresentOrElse(
                        deadline -> rooms.deadlines().schedule(room.pin(), deadline),
                        () -> rooms.deadlines().cancel(room.pin()));
        rooms.events().publish(new RoomEvent.RoomChanged(room.pin(), snapshot));
    }
}
