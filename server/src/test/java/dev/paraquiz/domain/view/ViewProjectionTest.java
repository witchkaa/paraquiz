package dev.paraquiz.domain.view;

import static dev.paraquiz.domain.TestGames.lobby;
import static dev.paraquiz.domain.TestGames.ok;
import static dev.paraquiz.domain.TestGames.started;
import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.TestGames.Game;
import dev.paraquiz.domain.TestQuizzes;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * NFR-1: the correct answer never reaches a player before the round ends. The domain views are plain records, so the
 * guarantee is asserted structurally (no component that could carry it) and behaviourally (null while it must be hidden).
 */
class ViewProjectionTest {

    private static List<String> componentNames(Class<? extends Record> type) {
        return Arrays.stream(type.getRecordComponents()).map(RecordComponent::getName).toList();
    }

    /** Asserts both projections of a QUESTION-phase room leak nothing about the answer. */
    private static void assertNothingLeaks(Game game) {
        assertThat(game.room().phase()).isEqualTo(Phase.QUESTION);
        HostView host = game.room().hostView();
        assertThat(host.question()).isNotNull();
        assertThat(host.reveal()).isNull();
        assertThat(host.analytics()).isNull();
        assertThat(host.toString()).doesNotContain("correctIndex");
        for (int i = 0; i < game.ids().size(); i++) {
            PlayerView view = game.player(i).view();
            assertThat(view.lastResult()).as("lastResult of player %d", i).isNull();
            assertThat(view.question()).isNotNull();
            assertThat(view.toString()).as("player %d view", i).doesNotContain("correctIndex");
        }
    }

    @Nested
    class NFR1Structure {

        @Test
        void playerQuestionCarriesOnlyTextChoicesCountAndTiming() {
            assertThat(componentNames(PlayerQuestion.class))
                    .containsExactlyInAnyOrder("text", "choicesCount", "timeLimitSec", "startedAt", "endsAt");
        }

        @Test
        void noQuestionProjectionHasACorrectIndexComponent() {
            assertThat(componentNames(PlayerQuestion.class)).doesNotContain("correctIndex");
            assertThat(componentNames(HostQuestion.class)).doesNotContain("correctIndex");
        }

        @Test
        void playerViewHasNoDirectCorrectIndexComponent() {
            assertThat(componentNames(PlayerView.class)).doesNotContain("correctIndex", "correctChoice", "choices");
        }

        @Test
        void theOnlyPlayerFacingCarrierOfTheAnswerIsAnswerResult() {
            assertThat(componentNames(AnswerResult.class))
                    .containsExactlyInAnyOrder("correct", "pointsGained", "streak", "correctIndex", "responseTimeMs");
            assertThat(componentNames(PlayerView.class)).contains("lastResult");
        }

        @Test
        void hostRevealIsASeparateNullableComponent() {
            assertThat(componentNames(HostView.class)).contains("reveal", "question", "analytics");
            assertThat(componentNames(RevealInfo.class)).containsExactlyInAnyOrder("correctIndex", "counts");
        }

        @Test
        void viewTypesAreRecordsAndQuestionFlagIsTheContractEnum() {
            for (Class<?> type : List.of(HostView.class, PlayerView.class, PlayerSummary.class, LeaderboardEntry.class,
                    HostQuestion.class, RevealInfo.class, PlayerQuestion.class, AnswerResult.class,
                    GameAnalytics.class, QuestionAnalytics.class)) {
                assertThat(type.isRecord()).as(type.getSimpleName()).isTrue();
            }
            assertThat(QuestionFlag.values())
                    .extracting(Enum::name)
                    .containsExactly("TOO_EASY", "TOO_HARD", "LOW_DISCRIMINATION", "NEGATIVE_DISCRIMINATION", "STRONG_DISTRACTOR");
        }
    }

    @Nested
    class NFR1Behaviour {

        @Test
        void nothingLeaksDuringTheFirstQuestion() {
            assertNothingLeaks(started());
        }

        @Test
        void nothingLeaksInTheLobbyEither() {
            Game game = lobby("Alice");
            PlayerView view = game.player(0).view();
            assertThat(view.lastResult()).isNull();
            assertThat(view.question()).isNull();
            assertThat(view.toString()).doesNotContain("correctIndex");
            assertThat(game.room().hostView().toString()).doesNotContain("correctIndex");
        }

        @Test
        void nothingLeaksAfterAPlayerAnsweredCorrectlyButTheRoundIsStillRunning() {
            Game game = started();
            game.answerOk(0, 0, 1); // Q0 correct index is 1
            assertNothingLeaks(game);
            assertThat(game.player(0).view().myAnswer()).isEqualTo(1);
        }

        @Test
        void nothingLeaksAfterAPlayerAnsweredWronglyButTheRoundIsStillRunning() {
            Game game = started();
            game.answerOk(0, 0, 0);
            assertNothingLeaks(game);
        }

        @Test
        void aPreviousRoundsResultDoesNotLeakIntoTheNextQuestion() {
            Game game = started();
            game.nextOk();
            assertThat(game.player(0).view().lastResult()).isNotNull();
            game.nextQuestion();
            assertThat(game.room().hostView().questionIndex()).isEqualTo(1);
            assertNothingLeaks(game);
        }

        @Test
        void choiceTextsNeverReachPlayersOnlyTheirCount() {
            Game game = started(TestQuizzes.of(2), "Alice", "Bob");
            PlayerView view = game.player(0).view();
            assertThat(view.question().choicesCount()).isEqualTo(4);
            assertThat(view.toString()).doesNotContain("right").doesNotContain("wrong 1");
            assertThat(game.room().hostView().question().choices()).contains("right", "wrong 1");
        }

        @Test
        void holdsForEveryQuestionOfAWholeGame() {
            Game game = started(TestQuizzes.of(4), "Alice", "Bob");
            for (int q = 0; q < 4; q++) {
                assertThat(game.room().hostView().questionIndex()).isEqualTo(q);
                assertNothingLeaks(game);
                game.answerOk(0, q, 0);
                assertNothingLeaks(game);
                game.nextOk(); // reveal: now the answer is allowed to show
                assertThat(game.player(0).view().lastResult().correctIndex()).isZero();
                if (q < 3) {
                    game.nextOk(); // leaderboard
                    game.nextOk(); // next question
                }
            }
            game.nextOk(); // reveal of the last question -> finished
            assertThat(game.room().hostView().phase()).isEqualTo(Phase.FINISHED);
        }

        @Test
        void theAnswerAppearsInTheRevealPhaseThroughLastResultAndHostReveal() {
            Game game = started();
            game.nextOk();
            assertThat(game.player(0).view().lastResult().correctIndex()).isEqualTo(1);
            assertThat(game.player(1).view().lastResult().correctIndex()).isEqualTo(1);
            assertThat(game.room().hostView().reveal().correctIndex()).isEqualTo(1);
        }

        @Test
        void aRoundClosedByTheTimerAlsoRevealsOnlyAfterTheTick() {
            Game game = started();
            game.advanceMillis(10_000);
            assertThat(game.room().tick()).isFalse(); // deadline is later than the display end
            assertNothingLeaks(game);
            game.advanceToDeadline();
            assertThat(game.room().tick()).isTrue();
            assertThat(game.player(0).view().lastResult().correctIndex()).isEqualTo(1);
        }
    }

    @Nested
    class HostViewProjection {

        @Test
        void analyticsIsNullInEveryPhaseButFinished() {
            Game game = started(TestQuizzes.of(1), "Alice", "Bob");
            assertThat(game.room().hostView().analytics()).isNull(); // question
            game.nextOk();
            assertThat(game.room().hostView().analytics()).isNull(); // reveal
            game.nextOk();
            assertThat(game.room().hostView().phase()).isEqualTo(Phase.FINISHED);
            assertThat(game.room().hostView().analytics()).isNotNull();
        }

        @Test
        void analyticsIsNullInTheLobbyAndTheLeaderboardPhase() {
            Game game = lobby("Alice", "Bob");
            assertThat(game.room().hostView().analytics()).isNull();
            ok(game.room().start());
            game.nextOk(); // reveal
            game.nextOk(); // leaderboard
            assertThat(game.room().hostView().phase()).isEqualTo(Phase.LEADERBOARD);
            assertThat(game.room().hostView().analytics()).isNull();
        }

        @Test
        void playerSummariesFollowJoinOrderAndCarryConnectionState() {
            Game game = lobby("Zed", "Amy", "Max");
            game.room().setConnected(game.id(1), false);
            assertThat(game.room().hostView().players())
                    .containsExactly(
                            new PlayerSummary(game.id(0), "Zed", 0, true),
                            new PlayerSummary(game.id(1), "Amy", 0, false),
                            new PlayerSummary(game.id(2), "Max", 0, true));
        }
    }
}
