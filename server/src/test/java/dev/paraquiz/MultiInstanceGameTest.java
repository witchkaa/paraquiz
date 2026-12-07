package dev.paraquiz;

import static dev.paraquiz.domain.TestGames.ok;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.redis.testcontainers.RedisContainer;
import dev.paraquiz.adapter.out.memory.InMemoryDeadlineScheduler;
import dev.paraquiz.adapter.out.memory.InMemoryJoinRateLimiter;
import dev.paraquiz.adapter.out.memory.InMemoryQuizRepository;
import dev.paraquiz.adapter.out.memory.InMemoryRoomEventBus;
import dev.paraquiz.adapter.out.memory.InMemoryRoomLock;
import dev.paraquiz.adapter.out.memory.InMemoryRoomStore;
import dev.paraquiz.adapter.out.memory.InMemoryTokenRegistry;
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
import dev.paraquiz.application.port.in.JoinedPlayer;
import dev.paraquiz.application.port.in.RejoinedPlayer;
import dev.paraquiz.application.port.out.RoomEvent;
import dev.paraquiz.domain.FakeClock;
import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.TestQuizzes;
import dev.paraquiz.domain.game.GameRoomSnapshot;
import dev.paraquiz.domain.game.GameRoomSnapshot.PlayerSnapshot;
import dev.paraquiz.domain.quiz.Quiz;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * NFR-9 / ADR-0011, the core proof that instances are stateless: two complete server stacks (each with its own Redis
 * connection, adapters and {@link GameService}) share one Redis. A game is played across both, instance A is shut down
 * in the middle of a question, and instance B finishes the game. The final scores must equal those of the same script
 * played on a single in-memory instance.
 *
 * <p>The stacks are wired by hand rather than as two Spring contexts so that both share one {@link FakeClock}
 * (synchronized wall clocks) and the deadline poll can be driven explicitly; the Spring wiring of the same adapters is
 * covered by {@code RedisAdaptersConfigTest}.
 */
@Testcontainers
class MultiInstanceGameTest {

    private static final Quiz QUIZ = TestQuizzes.sample(); // Q0 correct 1 (10 s), Q1 correct 0 (20 s), Q2 correct 2

    @Container
    static final RedisContainer REDIS = RedisTestSupport.container();

    /** What the game needs from "a server instance" in the scenario; implemented by Redis stacks and a memory one. */
    interface Node {
        GameService game();

        /** One run of the deadline poller: claim due PINs and handle them. */
        List<String> pollDeadlines();

        GameRoomSnapshot load(String pin);
    }

    /** One server instance on Redis: its own connection, its own subscription, its own use cases. */
    static final class RedisInstance implements Node, AutoCloseable {
        final RedisTestSupport.Connection connection;
        final RedisRoomEventBus bus;
        final RoomInfrastructure rooms;
        final GameService game;
        final FakeClock clock;
        final List<RoomEvent> received = new CopyOnWriteArrayList<>();

        RedisInstance(FakeClock clock) {
            this.clock = clock;
            connection = RedisTestSupport.connect(REDIS);
            var redis = connection.template();
            bus = new RedisRoomEventBus(connection.factory(), redis);
            bus.subscribe(received::add);
            rooms = new RoomInfrastructure(
                    new RedisRoomStore(redis),
                    new RedisRoomLock(redis),
                    bus,
                    new RedisDeadlineScheduler(redis),
                    new RedisTokenRegistry(redis),
                    new RedisJoinRateLimiter(redis));
            game = new GameService(
                    new InMemoryQuizRepository(List.of(QUIZ)),
                    rooms,
                    clock,
                    new SecureRandom(),
                    () -> UUID.randomUUID().toString(),
                    1_000);
        }

        @Override
        public GameService game() {
            return game;
        }

        @Override
        public List<String> pollDeadlines() {
            List<String> claimed = rooms.deadlines().due(clock.instant());
            claimed.forEach(pin -> ok(game.onDeadline(pin)));
            return claimed;
        }

        @Override
        public GameRoomSnapshot load(String pin) {
            return rooms.store().load(pin).orElseThrow();
        }

        List<Long> versionsSeen(String pin) {
            return received.stream()
                    .filter(event -> event instanceof RoomEvent.RoomChanged changed && changed.pin().equals(pin))
                    .map(event -> ((RoomEvent.RoomChanged) event).snapshot().version())
                    .toList();
        }

        @Override
        public void close() {
            bus.close();
            connection.close();
        }
    }

    /** The reference: one instance, everything in memory. */
    static final class MemoryInstance implements Node {
        final InMemoryRoomStore store = new InMemoryRoomStore();
        final InMemoryDeadlineScheduler deadlines = new InMemoryDeadlineScheduler();
        final FakeClock clock;
        final GameService game;

        MemoryInstance(FakeClock clock) {
            this.clock = clock;
            var rooms = new RoomInfrastructure(
                    store,
                    new InMemoryRoomLock(),
                    new InMemoryRoomEventBus(),
                    deadlines,
                    new InMemoryTokenRegistry(),
                    new InMemoryJoinRateLimiter(clock));
            game = new GameService(
                    new InMemoryQuizRepository(List.of(QUIZ)),
                    rooms,
                    clock,
                    new SecureRandom(),
                    () -> UUID.randomUUID().toString(),
                    1_000);
        }

        @Override
        public GameService game() {
            return game;
        }

        @Override
        public List<String> pollDeadlines() {
            List<String> claimed = deadlines.due(clock.instant());
            claimed.forEach(pin -> ok(game.onDeadline(pin)));
            return claimed;
        }

        @Override
        public GameRoomSnapshot load(String pin) {
            return store.load(pin).orElseThrow();
        }
    }

    /** What the scenario observed, for the assertions and the comparison with the reference run. */
    record Outcome(
            String pin,
            Map<String, Integer> scoresByNickname,
            List<Integer> claimsPerDeadline,
            GameRoomSnapshot finalSnapshot) {}

    /** Hooks the Redis run uses to make extra assertions at the interesting moments; no-ops for the reference. */
    interface Probe {
        default void afterJoins(String pin) {}

        default void failover() {}
    }

    /**
     * The game, step by step. Host on A, Alice on A, Bob and Carol on B. Q0 ends by the deadline (Carol is silent), polled
     * by both instances at once. Q1: Alice answers on A, then A dies; Bob answers on B, the deadline is handled by B.
     * Q2: Alice rejoins on B with the session token A issued; everyone answers on B; the game finishes on B.
     */
    static Outcome play(Node a, Node b, FakeClock clock, Probe probe) throws Exception {
        CreatedRoom room = ok(a.game().createRoom(QUIZ.id(), Optional.empty(), "198.51.100.9"));
        String pin = room.pin();
        JoinedPlayer alice = ok(a.game().join(pin, "Alice", "198.51.100.1"));
        JoinedPlayer bob = ok(b.game().join(pin, "Bob", "198.51.100.2"));
        JoinedPlayer carol = ok(b.game().join(pin, "Carol", "198.51.100.3"));
        probe.afterJoins(pin);

        // Q0: host command on the other instance, answers on both
        ok(b.game().start(pin, room.hostToken()));
        clock.advanceMillis(1_500);
        ok(a.game().answer(pin, alice.playerId(), 0, 1, Duration.ZERO));
        clock.advanceMillis(3_000);
        ok(b.game().answer(pin, bob.playerId(), 0, 1, Duration.ZERO)); // Carol stays silent
        List<Integer> claims = new ArrayList<>();
        clock.advance(Duration.ofSeconds(15)); // past the round deadline (10 s + grace + max compensation)
        claims.add(pollConcurrently(a, b));
        assertThat(a.load(pin).phase()).isEqualTo(Phase.REVEAL);

        // Q1: Alice answers on A, then A goes away in the middle of the question
        ok(a.game().next(pin, room.hostToken(), Phase.REVEAL, 0));
        ok(a.game().next(pin, room.hostToken(), Phase.LEADERBOARD, 0));
        assertThat(b.load(pin).phase()).isEqualTo(Phase.QUESTION);
        clock.advanceMillis(2_000);
        ok(a.game().answer(pin, alice.playerId(), 1, 0, Duration.ZERO));
        probe.failover();
        clock.advanceMillis(4_000);
        ok(b.game().answer(pin, bob.playerId(), 1, 1, Duration.ZERO));
        clock.advanceMillis(1_000);
        assertThat(b.pollDeadlines()).as("not due yet").isEmpty();
        clock.advance(Duration.ofSeconds(20)); // Carol stays silent: the deadline closes the round
        claims.add(b.pollDeadlines().size());
        assertThat(b.load(pin).phase()).isEqualTo(Phase.REVEAL);

        // Q2: Alice's connection lands on B and resumes with the token A issued
        assertThat(ok(b.game().rejoin(pin, alice.sessionToken())).playerId()).isEqualTo(alice.playerId());
        ok(b.game().next(pin, room.hostToken(), Phase.REVEAL, 1));
        ok(b.game().next(pin, room.hostToken(), Phase.LEADERBOARD, 1));
        clock.advanceMillis(700);
        ok(b.game().answer(pin, carol.playerId(), 2, 2, Duration.ZERO));
        clock.advanceMillis(1_100);
        ok(b.game().answer(pin, alice.playerId(), 2, 2, Duration.ZERO));
        ok(b.game().answer(pin, bob.playerId(), 2, 0, Duration.ZERO)); // everyone answered -> reveal
        assertThat(b.load(pin).phase()).isEqualTo(Phase.REVEAL);
        ok(b.game().next(pin, room.hostToken(), Phase.REVEAL, 2));

        GameRoomSnapshot last = b.load(pin);
        assertThat(last.phase()).isEqualTo(Phase.FINISHED);
        Map<String, Integer> scores =
                last.players().stream().collect(Collectors.toMap(PlayerSnapshot::nickname, PlayerSnapshot::score));
        return new Outcome(pin, scores, claims, last);
    }

    /** Both instances run their poller at the same moment; returns how many PIN claims they made together. */
    private static int pollConcurrently(Node a, Node b) throws Exception {
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<List<String>> fromA = pool.submit(a::pollDeadlines);
            Future<List<String>> fromB = pool.submit(b::pollDeadlines);
            return fromA.get(10, TimeUnit.SECONDS).size() + fromB.get(10, TimeUnit.SECONDS).size();
        }
    }

    private RedisInstance instanceA;
    private RedisInstance instanceB;
    private final FakeClock clock = new FakeClock();

    @BeforeEach
    void startInstances() {
        instanceA = new RedisInstance(clock);
        instanceB = new RedisInstance(clock);
        RedisTestSupport.flushAll(instanceA.connection);
    }

    @AfterEach
    void stopInstances() {
        for (RedisInstance instance : List.of(instanceA, instanceB)) {
            try {
                instance.close();
            } catch (RuntimeException alreadyClosed) {
                // instance A is closed by the failover already
            }
        }
    }

    @Nested
    class NFR9TwoInstancesAndFailover {

        @Test
        void aGameSpreadOverTwoInstancesSurvivesTheLossOfOneWithScoresIntact() throws Exception {
            List<Long> versionsOnABeforeFailover = new ArrayList<>();
            Probe probe = new Probe() {
                @Override
                public void afterJoins(String pin) {
                    // each instance hears about the changes made on the other one, via Redis
                    await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                        assertThat(lastSnapshotSeen(instanceA, pin).players())
                                .extracting(PlayerSnapshot::nickname)
                                .containsExactly("Alice", "Bob", "Carol"); // Bob and Carol joined on B
                        assertThat(instanceB.versionsSeen(pin)).first().isEqualTo(0L); // created on A
                    });
                }

                @Override
                public void failover() {
                    versionsOnABeforeFailover.addAll(instanceA.versionsSeen(instanceA.received.getLast().pin()));
                    instanceA.close();
                }
            };

            Outcome redis = play(instanceA, instanceB, clock, probe);

            // the deadline of Q0 was polled by both instances at once and handled once; Q1's by B alone
            assertThat(redis.claimsPerDeadline()).containsExactly(1, 1);

            // B's listener saw every change, including those made on A, in version order, up to the final state
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(instanceB.versionsSeen(redis.pin()))
                            .last()
                            .isEqualTo(redis.finalSnapshot().version()));
            assertThat(instanceB.versionsSeen(redis.pin())).isSorted().doesNotHaveDuplicates();
            assertThat(versionsOnABeforeFailover).isNotEmpty().isSorted().doesNotHaveDuplicates();

            // Alice's Q1 answer was accepted by A right before it died and survived in Redis
            PlayerSnapshot alice = redis.finalSnapshot().players().stream()
                    .filter(p -> p.nickname().equals("Alice"))
                    .findFirst()
                    .orElseThrow();
            assertThat(alice.answers()).containsOnlyKeys(0, 1, 2);

            // and the result is exactly what one in-memory instance computes for the same game
            FakeClock referenceClock = new FakeClock();
            MemoryInstance reference = new MemoryInstance(referenceClock);
            Outcome expected = play(reference, reference, referenceClock, new Probe() {});
            assertThat(redis.scoresByNickname())
                    .isEqualTo(expected.scoresByNickname())
                    .allSatisfy((nickname, score) -> assertThat(score).isPositive());
            assertThat(redis.claimsPerDeadline()).isEqualTo(expected.claimsPerDeadline());
        }

        private static GameRoomSnapshot lastSnapshotSeen(RedisInstance instance, String pin) {
            return instance.received.stream()
                    .filter(event -> event instanceof RoomEvent.RoomChanged changed && changed.pin().equals(pin))
                    .map(event -> ((RoomEvent.RoomChanged) event).snapshot())
                    .reduce((first, second) -> second)
                    .orElseThrow();
        }
    }

    /**
     * Review R6: a phone switches networks. The new socket lands on B and rejoins; only then does A notice that the old
     * socket closed. A has no local connection of the player left, so it reports a disconnect, with the epoch the old
     * socket was bound with. That stale disconnect must not mark the active player offline, or the next round would
     * auto-reveal without waiting for them (FR-11).
     */
    @Nested
    class FR16ALateCloseOnTheOldInstance {

        @Test
        void doesNotMarkThePlayerWhoRejoinedOnTheOtherInstanceOffline() {
            CreatedRoom room = ok(instanceA.game().createRoom(QUIZ.id(), Optional.empty(), "198.51.100.9"));
            String pin = room.pin();
            JoinedPlayer alice = ok(instanceA.game().join(pin, "Alice", "198.51.100.1"));
            JoinedPlayer bob = ok(instanceA.game().join(pin, "Bob", "198.51.100.2"));

            RejoinedPlayer moved = ok(instanceB.game().rejoin(pin, alice.sessionToken()));
            assertThat(moved.epoch()).isGreaterThan(alice.epoch());

            ok(instanceA.game().setConnected(pin, alice.playerId(), false, alice.epoch())); // the late close on A
            assertThat(connected(pin, "Alice")).isTrue();

            // the game goes on: Bob answering alone does not close the round while Alice is still thinking
            ok(instanceB.game().start(pin, room.hostToken()));
            ok(instanceB.game().answer(pin, bob.playerId(), 0, 1, Duration.ZERO));
            assertThat(instanceB.load(pin).phase()).isEqualTo(Phase.QUESTION);

            // the close of the socket that is current does count
            ok(instanceB.game().setConnected(pin, alice.playerId(), false, moved.epoch()));
            assertThat(connected(pin, "Alice")).isFalse();
            assertThat(instanceB.load(pin).phase()).isEqualTo(Phase.REVEAL); // now everyone connected has answered
        }

        private boolean connected(String pin, String nickname) {
            return instanceB.load(pin).players().stream()
                    .filter(p -> p.nickname().equals(nickname))
                    .findFirst()
                    .orElseThrow()
                    .connected();
        }
    }
}
