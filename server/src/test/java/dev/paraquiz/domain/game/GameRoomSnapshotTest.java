package dev.paraquiz.domain.game;

import static dev.paraquiz.domain.TestGames.lobby;
import static dev.paraquiz.domain.TestGames.ok;
import static dev.paraquiz.domain.TestGames.started;
import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.domain.ErrorCode;
import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.Result;
import dev.paraquiz.domain.TestGames.Game;
import dev.paraquiz.domain.TestQuizzes;
import dev.paraquiz.domain.view.AnswerResult;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** NFR-9 / ADR-0011: a room must survive being stored and restored (Redis), bit for bit. */
class GameRoomSnapshotTest {

    private static final int Q0_CORRECT = 1;

    private static Supplier<String> idsWithPrefix(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return () -> prefix + counter.incrementAndGet();
    }

    private static GameRoom restoreOf(Game game) {
        return GameRoom.restore(game.room().snapshot(), game.clock(), idsWithPrefix("restored-"));
    }

    /** Everything observable from the outside, compared between two rooms. */
    private static void assertSameObservableState(Game game, GameRoom a, GameRoom b) {
        assertThat(b.pin()).isEqualTo(a.pin());
        assertThat(b.phase()).isEqualTo(a.phase());
        assertThat(b.version()).isEqualTo(a.version());
        assertThat(b.roundEndsAt()).isEqualTo(a.roundEndsAt());
        assertThat(b.roundDeadline()).isEqualTo(a.roundDeadline());
        assertThat(b.hostView()).isEqualTo(a.hostView());
        for (String id : game.ids()) {
            assertThat(b.hasPlayer(id)).isEqualTo(a.hasPlayer(id));
            if (a.hasPlayer(id)) {
                assertThat(b.playerView(id)).isEqualTo(a.playerView(id));
            }
        }
        assertThat(b.analytics()).isEqualTo(a.analytics());
        assertThat(b.snapshot()).isEqualTo(a.snapshot());
    }

    /** Applies the same command to the original and to the restored room and compares the results. */
    private static void both(Game game, GameRoom restored, Consumer<GameRoom> command) {
        command.accept(game.room());
        command.accept(restored);
        assertSameObservableState(game, game.room(), restored);
    }

    @Nested
    class RoundTrip {

        @Test
        void restoredLobbyHasTheSameStateAndKeepsAcceptingJoins() {
            Game game = lobby("Alice", "Bob");
            GameRoom restored = restoreOf(game);
            assertSameObservableState(game, game.room(), restored);

            assertThat(ok(restored.join("Carol"))).isEqualTo("restored-1");
            assertThat(restored.hostView().players()).hasSize(3);
            assertThat(restored.join("alice")).isEqualTo(Result.err(ErrorCode.NICKNAME_TAKEN));
        }

        @Test
        void snapshotOfARestoredRoomEqualsTheOriginalSnapshot() {
            Game game = started();
            game.answerOk(0, 0, Q0_CORRECT);
            GameRoom restored = restoreOf(game);
            assertThat(restored.snapshot()).isEqualTo(game.room().snapshot());
            assertThat(GameRoom.restore(restored.snapshot(), game.clock(), idsWithPrefix("x-")).snapshot())
                    .isEqualTo(game.room().snapshot());
        }

        @Test
        void restoredMidQuestionRoomHasTheSameViewsDeadlinesAndVersion() {
            Game game = started("Alice", "Bob", "Carol");
            game.advanceMillis(2_000);
            game.answerOk(0, 0, Q0_CORRECT, Duration.ofMillis(100));
            game.advanceMillis(1_000);
            game.answerOk(1, 0, 0);
            GameRoom restored = restoreOf(game);
            assertThat(restored.phase()).isEqualTo(Phase.QUESTION);
            assertSameObservableState(game, game.room(), restored);
        }

        @Test
        void restoredRoomContinuesIdenticallyThroughAWholeGame() {
            Game game = started("Alice", "Bob", "Carol");
            game.advanceMillis(2_000);
            game.answerOk(0, 0, Q0_CORRECT, Duration.ofMillis(100));
            game.advanceMillis(1_000);
            game.answerOk(1, 0, 0);
            GameRoom restored = restoreOf(game);
            String alice = game.id(0);
            String bob = game.id(1);
            String carol = game.id(2);

            game.advanceMillis(1_000);
            both(game, restored, r -> ok(r.answer(carol, 0, Q0_CORRECT, Duration.ofMillis(50)))); // last answer -> reveal
            assertThat(restored.phase()).isEqualTo(Phase.REVEAL);
            both(game, restored, r -> ok(r.next(r.phase(), r.questionIndex()))); // leaderboard
            both(game, restored, r -> ok(r.next(r.phase(), r.questionIndex()))); // question 1 (20 s)
            game.advanceMillis(2_500);
            both(game, restored, r -> ok(r.answer(alice, 1, 0, Duration.ZERO)));
            both(game, restored, r -> ok(r.answer(bob, 1, 1, Duration.ZERO)));
            game.advanceToDeadline();
            both(game, restored, r -> assertThat(r.tick()).isTrue()); // Carol never answered Q1
            both(game, restored, r -> ok(r.next(r.phase(), r.questionIndex()))); // leaderboard
            both(game, restored, r -> ok(r.next(r.phase(), r.questionIndex()))); // question 2
            both(game, restored, r -> ok(r.answer(alice, 2, 2, Duration.ZERO)));
            both(game, restored, r -> ok(r.next(r.phase(), r.questionIndex()))); // reveal
            both(game, restored, r -> ok(r.next(r.phase(), r.questionIndex()))); // finished
            assertThat(restored.phase()).isEqualTo(Phase.FINISHED);
            assertThat(restored.analytics()).isPresent();
        }

        @Test
        void streaksSurviveARestoreSoTheBonusKeepsGrowing() {
            Game game = started(TestQuizzes.of(3), "Alice");
            game.answerOk(0, 0, 0); // 1000, streak 1
            game.nextQuestion();
            game.answerOk(0, 1, 0); // 1100, streak 2
            game.nextOk(); // leaderboard
            GameRoom restored = restoreOf(game);
            String alice = game.id(0);

            ok(restored.next(Phase.LEADERBOARD, 1)); // question 2
            ok(restored.answer(alice, 2, 0, Duration.ZERO));
            AnswerResult result = restored.playerView(alice).lastResult();
            assertThat(result.streak()).isEqualTo(3);
            assertThat(result.pointsGained()).isEqualTo(1200);
            assertThat(restored.playerView(alice).score()).isEqualTo(1000 + 1100 + 1200);
        }

        @Test
        void answersAreRestoredSoDoubleAnswersAreStillRejected() {
            Game game = started();
            game.answerOk(0, 0, 2);
            GameRoom restored = restoreOf(game);
            assertThat(restored.answer(game.id(0), 0, 3, Duration.ZERO)).isEqualTo(Result.err(ErrorCode.ALREADY_ANSWERED));
            assertThat(restored.playerView(game.id(0)).myAnswer()).isEqualTo(2);
        }

        @Test
        void effectiveAnswerTimesAreRestoredSoScoringIsUnchanged() {
            Game game = started("Alice", "Bob");
            game.advanceMillis(4_000);
            game.answerOk(0, 0, Q0_CORRECT, Duration.ofMillis(400)); // effective 3600 ms
            GameRoom restored = restoreOf(game);
            game.advanceMillis(3_000);
            both(game, restored, r -> ok(r.answer(game.id(1), 0, Q0_CORRECT, Duration.ZERO))); // effective 7000 ms
            assertThat(restored.playerView(game.id(0)).lastResult().responseTimeMs()).isEqualTo(3_600L);
            assertThat(restored.playerView(game.id(0)).lastResult().pointsGained()).isEqualTo(820); // 1000 * (1 - 0.36 / 2)
        }

        @Test
        void connectionFlagsAreRestoredAndStillDriveTheAutoReveal() {
            Game game = started("Alice", "Bob", "Carol");
            game.room().setConnected(game.id(2), false);
            game.answerOk(0, 0, 0);
            GameRoom restored = restoreOf(game);
            assertThat(restored.hostView().players().get(2).connected()).isFalse();
            both(game, restored, r -> ok(r.answer(game.id(1), 0, 0, Duration.ZERO)));
            assertThat(restored.phase()).isEqualTo(Phase.REVEAL);
        }

        @Test
        void tickOnARestoredRoomClosesTheRoundAtTheSameDeadline() {
            Game game = started();
            GameRoom restored = restoreOf(game);
            game.advance(Duration.ofSeconds(10).plus(LatencyCompensation.LATE_GRACE).plus(LatencyCompensation.MAX).minusMillis(1));
            assertThat(restored.tick()).isFalse();
            game.advanceMillis(1);
            assertThat(restored.tick()).isTrue();
            assertThat(game.room().tick()).isTrue();
            assertSameObservableState(game, game.room(), restored);
        }

        @Test
        void restoredFinishedRoomKeepsItsAnalyticsAndLeaderboard() {
            Game game = started(TestQuizzes.of(1), "Alice", "Bob");
            game.advanceMillis(1_000);
            game.answerOk(0, 0, 0);
            game.answerOk(1, 0, 2);
            game.nextOk();
            assertThat(game.room().phase()).isEqualTo(Phase.FINISHED);
            GameRoom restored = restoreOf(game);
            assertSameObservableState(game, game.room(), restored);
            assertThat(restored.analytics()).isPresent();
            assertThat(restored.hostView().analytics()).isNotNull();
        }

        @Test
        void restoredRoomStartsFromTheSnapshotAndIsIndependentOfTheOriginal() {
            Game game = started();
            GameRoom restored = restoreOf(game);
            ok(restored.answer(game.id(0), 0, 0, Duration.ZERO));
            assertThat(game.room().hostView().answeredCount()).isZero();
            assertThat(restored.hostView().answeredCount()).isEqualTo(1);
            assertThat(restored.version()).isGreaterThan(game.room().version());
        }
    }

    @Nested
    class SnapshotsAreImmutableValues {

        @Test
        void aSnapshotDoesNotChangeWhenTheRoomMovesOn() {
            Game game = started();
            GameRoomSnapshot before = game.room().snapshot();
            GameRoomSnapshot beforeAgain = game.room().snapshot();
            assertThat(before).isEqualTo(beforeAgain);

            game.answerOk(0, 0, Q0_CORRECT);
            game.nextOk();

            assertThat(before).isEqualTo(beforeAgain);
            assertThat(game.room().snapshot()).isNotEqualTo(before);
        }

        @Test
        void restoringAnOldSnapshotRewindsToThatMoment() {
            Game game = started();
            GameRoomSnapshot before = game.room().snapshot();
            long versionBefore = game.room().version();
            game.answerOk(0, 0, Q0_CORRECT);
            game.answerOk(1, 0, Q0_CORRECT);
            assertThat(game.room().phase()).isEqualTo(Phase.REVEAL);

            GameRoom rewound = GameRoom.restore(before, game.clock(), idsWithPrefix("r-"));
            assertThat(rewound.phase()).isEqualTo(Phase.QUESTION);
            assertThat(rewound.version()).isEqualTo(versionBefore);
            assertThat(rewound.hostView().answeredCount()).isZero();
        }

        @Test
        void aRejectedCommandLeavesTheSnapshotUntouched() {
            Game game = started();
            GameRoomSnapshot before = game.room().snapshot();
            game.room().join("Late");
            game.answer(0, 3, 0);
            game.room().start();
            assertThat(game.room().snapshot()).isEqualTo(before);
        }
    }
}
