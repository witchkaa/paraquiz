package dev.paraquiz.adapter.out.redis;

import static dev.paraquiz.domain.TestGames.ok;
import static org.assertj.core.api.Assertions.assertThat;

import com.redis.testcontainers.RedisContainer;
import dev.paraquiz.domain.FakeClock;
import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.TestGames;
import dev.paraquiz.domain.game.GameRoom;
import dev.paraquiz.domain.game.GameRoomSnapshot;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class RedisRoomStoreTest {

    @Container
    static final RedisContainer REDIS = RedisTestSupport.container();

    static RedisTestSupport.Connection connection;
    RedisRoomStore store;

    @BeforeAll
    static void connect() {
        connection = RedisTestSupport.connect(REDIS);
    }

    @AfterAll
    static void disconnect() {
        connection.close();
    }

    @BeforeEach
    void setUp() {
        RedisTestSupport.flushAll(connection);
        store = new RedisRoomStore(connection.template());
    }

    /**
     * Mid-game: Q1 running, everyone has a Q0 history and a score or streak, Bob has answered Q1 with compensation,
     * Carol is disconnected, Alice has not answered yet.
     */
    private static TestGames.Game midGame() {
        TestGames.Game game = TestGames.started("Alice", "Bob", "Carol");
        game.advanceMillis(1_234);
        game.answerOk(0, 0, 1); // correct
        game.advanceMillis(2_000);
        game.answerOk(1, 0, 3); // wrong
        game.answerOk(2, 0, 1); // correct; everyone answered -> reveal
        game.nextQuestion();
        game.advanceMillis(777);
        game.answerOk(1, 1, 0, Duration.ofMillis(120));
        game.room().setConnected(game.id(2), false);
        return game;
    }

    @Nested
    class NFR9SnapshotRoundTrip {

        @Test
        void aMidGameSnapshotSurvivesJsonUnchanged() {
            GameRoomSnapshot original = midGame().room().snapshot();
            assertThat(original.questionStartedAt()).isPresent();
            assertThat(original.players().get(0).answers()).containsKey(0);

            store.save(original);

            assertThat(store.load(original.pin())).contains(original);
        }

        @Test
        void aLobbySnapshotWithEmptyOptionalSurvivesJsonUnchanged() {
            GameRoomSnapshot lobby = TestGames.lobby("Alice").room().snapshot();
            assertThat(lobby.questionStartedAt()).isEmpty();

            store.save(lobby);

            assertThat(store.load(lobby.pin())).contains(lobby);
        }

        @Test
        void aRoomRestoredFromRedisContinuesExactlyLikeTheOriginal() {
            TestGames.Game game = midGame();
            store.save(game.room().snapshot());
            FakeClock twinClock = new FakeClock(game.clock().instant());
            GameRoom twin = GameRoom.restore(
                    store.load(TestGames.PIN).orElseThrow(), twinClock, TestGames.sequentialIds());

            Consumer<GameRoom> rest = room -> {
                ok(room.answer(game.id(0), 1, 1, Duration.ZERO)); // Alice, last connected player -> reveal
                ok(room.next(room.phase(), room.questionIndex())); // leaderboard
                ok(room.next(room.phase(), room.questionIndex())); // Q2
                ok(room.answer(game.id(1), 2, 2, Duration.ZERO));
            };
            game.advanceMillis(500);
            twinClock.advanceMillis(500);
            rest.accept(game.room());
            rest.accept(twin);
            game.advanceToDeadline();
            twinClock.advance(Duration.between(twinClock.instant(), game.clock().instant()));
            assertThat(game.room().tick()).isTrue();
            assertThat(twin.tick()).isTrue();

            assertThat(twin.snapshot()).isEqualTo(game.room().snapshot());
            assertThat(twin.hostView()).isEqualTo(game.room().hostView());
            assertThat(twin.phase()).isEqualTo(Phase.REVEAL);
        }

        @Test
        void instantsKeepNanosecondPrecision() {
            TestGames.Game game = TestGames.builder().players("Alice").build();
            game.advance(Duration.ofNanos(123_456_789));
            ok(game.room().start());
            GameRoomSnapshot snapshot = game.room().snapshot();

            store.save(snapshot);

            Instant started = store.load(snapshot.pin()).orElseThrow().questionStartedAt().orElseThrow();
            assertThat(started).isEqualTo(snapshot.questionStartedAt().orElseThrow());
        }
    }

    @Nested
    class Lifecycle {

        @Test
        void unknownPinLoadsEmptyAndDoesNotExist() {
            assertThat(store.load("000000")).isEmpty();
            assertThat(store.exists("000000")).isFalse();
        }

        @Test
        void saveExistsDelete() {
            GameRoomSnapshot lobby = TestGames.lobby("Alice").room().snapshot();
            store.save(lobby);
            assertThat(store.exists(lobby.pin())).isTrue();

            store.delete(lobby.pin());

            assertThat(store.exists(lobby.pin())).isFalse();
            assertThat(store.load(lobby.pin())).isEmpty();
        }

        @Test
        void everySaveRefreshesTheThirtyMinuteTtl() {
            GameRoomSnapshot lobby = TestGames.lobby("Alice").room().snapshot();
            store.save(lobby);
            connection.template().expire(RedisRoomStore.key(lobby.pin()), Duration.ofSeconds(5));

            store.save(lobby);

            Long ttl = connection.template().getExpire(RedisRoomStore.key(lobby.pin()), TimeUnit.SECONDS);
            assertThat(ttl).isBetween(RedisRoomStore.DEFAULT_TTL.toSeconds() - 5, RedisRoomStore.DEFAULT_TTL.toSeconds());
        }

        @Test
        void theStoredValueIsReadableJsonUnderRoomPin() {
            store.save(TestGames.lobby("Alice").room().snapshot());

            String raw = connection.template().opsForValue().get("room:" + TestGames.PIN);

            assertThat(raw).startsWith("{").contains("\"phase\":\"LOBBY\"").contains("\"nickname\":\"Alice\"");
        }
    }
}
