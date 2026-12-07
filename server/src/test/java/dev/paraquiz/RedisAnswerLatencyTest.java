package dev.paraquiz;

import static dev.paraquiz.domain.TestGames.ok;
import static org.assertj.core.api.Assertions.assertThat;

import com.redis.testcontainers.RedisContainer;
import dev.paraquiz.adapter.out.memory.InMemoryQuizRepository;
import dev.paraquiz.adapter.out.redis.RedisDeadlineScheduler;
import dev.paraquiz.adapter.out.redis.RedisJoinRateLimiter;
import dev.paraquiz.adapter.out.redis.RedisRoomEventBus;
import dev.paraquiz.adapter.out.redis.RedisRoomLock;
import dev.paraquiz.adapter.out.redis.RedisRoomStore;
import dev.paraquiz.adapter.out.redis.RedisTestSupport;
import dev.paraquiz.adapter.out.redis.RedisTokenRegistry;
import dev.paraquiz.application.GameService;
import dev.paraquiz.application.RoomInfrastructure;
import dev.paraquiz.application.port.in.CreatedRoom;
import dev.paraquiz.domain.FakeClock;
import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.TestQuizzes;
import dev.paraquiz.domain.quiz.Quiz;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * A rough local number for ADR-0016 (load test input), not a benchmark: the average wall time of one
 * {@code GameService.answer} (lock + load + save + reschedule + publish + unlock) against a Testcontainers Redis, over
 * 500 sequential answers. Printed as {@code [measure] ...}; it only asserts that every answer was accepted.
 */
@Testcontainers
class RedisAnswerLatencyTest {

    private static final int ANSWERS = 500;

    @Container
    static final RedisContainer REDIS = RedisTestSupport.container();

    static RedisTestSupport.Connection connection;
    static RedisRoomEventBus bus;

    @BeforeAll
    static void connect() {
        connection = RedisTestSupport.connect(REDIS);
        bus = new RedisRoomEventBus(connection.factory(), connection.template());
    }

    @AfterAll
    static void disconnect() {
        bus.close();
        connection.close();
    }

    private static GameService service(Quiz quiz, FakeClock clock) {
        var redis = connection.template();
        var rooms = new RoomInfrastructure(
                new RedisRoomStore(redis),
                new RedisRoomLock(redis),
                bus,
                new RedisDeadlineScheduler(redis),
                new RedisTokenRegistry(redis),
                new RedisJoinRateLimiter(redis, Integer.MAX_VALUE, Duration.ofMinutes(1)));
        return new GameService(
                new InMemoryQuizRepository(List.of(quiz)),
                rooms,
                clock,
                new SecureRandom(),
                () -> UUID.randomUUID().toString(),
                1_000);
    }

    @Test
    void fiveHundredAnswersInOneBigRoom() {
        Quiz quiz = TestQuizzes.of(1);
        GameService game = service(quiz, new FakeClock());
        CreatedRoom room = ok(game.createRoom(quiz.id(), Optional.empty(), "10.0.0.1"));
        List<String> players = new ArrayList<>();
        long joinNanos = timed(() -> {
            for (int i = 0; i < ANSWERS; i++) {
                players.add(ok(game.join(room.pin(), "P" + i, "10.0.0." + i)).playerId());
            }
        });
        ok(game.start(room.pin(), room.hostToken()));

        long answerNanos = timed(() -> players.forEach(id -> ok(game.answer(room.pin(), id, 0, 0, Duration.ZERO))));

        report("join, room growing to 500 players", joinNanos);
        report("answer, 500-player room (snapshot ~" + snapshotKb(room.pin()) + " KB)", answerNanos);
    }

    @Test
    void fiveHundredAnswersInASmallRoom() {
        int playersCount = 10;
        int questions = ANSWERS / playersCount;
        Quiz quiz = TestQuizzes.of(questions);
        GameService game = service(quiz, new FakeClock());
        CreatedRoom room = ok(game.createRoom(quiz.id(), Optional.empty(), "10.0.0.1"));
        List<String> players = new ArrayList<>();
        for (int i = 0; i < playersCount; i++) {
            players.add(ok(game.join(room.pin(), "P" + i, "10.0.1." + i)).playerId());
        }
        ok(game.start(room.pin(), room.hostToken()));

        long total = 0;
        for (int q = 0; q < questions; q++) {
            int question = q;
            total += timed(() -> players.forEach(id -> ok(game.answer(room.pin(), id, question, 0, Duration.ZERO))));
            if (q < questions - 1) {
                ok(game.next(room.pin(), room.hostToken(), Phase.REVEAL, question)); // reveal -> leaderboard
                ok(game.next(room.pin(), room.hostToken(), Phase.LEADERBOARD, question)); // next question
            }
        }

        report("answer, 10-player room over 50 questions (snapshot ~" + snapshotKb(room.pin()) + " KB)", total);
    }

    private static long timed(Runnable action) {
        LongSupplier now = System::nanoTime;
        long start = now.getAsLong();
        action.run();
        return now.getAsLong() - start;
    }

    private static long snapshotKb(String pin) {
        String json = connection.template().opsForValue().get("room:" + pin);
        assertThat(json).isNotNull();
        return json.length() / 1024;
    }

    private static void report(String what, long totalNanos) {
        System.out.printf("[measure] %s: %d ops, avg %.3f ms%n", what, ANSWERS, totalNanos / 1e6 / ANSWERS);
    }
}
