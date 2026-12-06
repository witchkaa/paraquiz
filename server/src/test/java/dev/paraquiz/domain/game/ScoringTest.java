package dev.paraquiz.domain.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class ScoringTest {

    private static final Duration LIMIT = Duration.ofSeconds(10);

    private static int correct(long elapsedMs, int streak, Duration limit) {
        return Scoring.points(true, Duration.ofMillis(elapsedMs), limit, streak);
    }

    private static int correct(long elapsedMs, int streak) {
        return correct(elapsedMs, streak, LIMIT);
    }

    private static int correct(long elapsedMs) {
        return correct(elapsedMs, 1);
    }

    @Test
    void exposesTheScoringConstants() {
        assertThat(Scoring.MAX_POINTS).isEqualTo(1000);
        assertThat(Scoring.STREAK_STEP).isEqualTo(100);
        assertThat(Scoring.MAX_STREAK_BONUS).isEqualTo(500);
    }

    @Nested
    class FR13PointsForSpeed {

        @Test
        void givesTheMaximum1000ForAnInstantCorrectAnswer() {
            assertThat(correct(0)).isEqualTo(1000);
        }

        @Test
        void givesTheMinimum500AtTheVeryEndOfTheTimeLimit() {
            assertThat(correct(LIMIT.toMillis())).isEqualTo(500);
        }

        @Test
        void gives750AtHalfOfTheTimeLimit() {
            assertThat(correct(5_000)).isEqualTo(750);
        }

        @Test
        void decreasesLinearlyAQuarterOfTheTimeGives875() {
            assertThat(correct(2_500)).isEqualTo(875);
        }

        @Test
        void neverGoesBelow500WhenElapsedExceedsTheLimit() {
            assertThat(correct(LIMIT.toMillis() + 250)).isEqualTo(500);
            assertThat(correct(LIMIT.toMillis() * 100)).isEqualTo(500);
        }

        @Test
        void neverExceeds1000WhenElapsedIsNegative() {
            assertThat(correct(-500)).isEqualTo(1000);
        }

        @Test
        void roundsToTheNearestInteger() {
            // 1000 * (1 - 0.3333 / 2) = 833.35
            assertThat(correct(3333)).isEqualTo(833);
            // 1000 * (1 - 0.0001 / 2) = 999.95
            assertThat(correct(1)).isEqualTo(1000);
            // 1000 * (1 - 0.6667 / 2) = 666.65
            assertThat(correct(6667)).isEqualTo(667);
        }

        @Test
        void scalesWithTheTimeLimitNotWithAbsoluteMilliseconds() {
            assertThat(correct(10_000, 1, Duration.ofSeconds(20))).isEqualTo(750);
            assertThat(correct(2_500, 1, Duration.ofSeconds(5))).isEqualTo(750);
        }

        @Test
        void isMonotonicallyNonIncreasingInElapsedTime() {
            int previous = Integer.MAX_VALUE;
            for (long elapsed = 0; elapsed <= LIMIT.toMillis(); elapsed += 250) {
                int points = correct(elapsed);
                assertThat(points).isLessThanOrEqualTo(previous);
                previous = points;
            }
        }
    }

    @Nested
    class FR13IncorrectAnswers {

        @Test
        void gives0ForAnIncorrectAnswer() {
            assertThat(Scoring.points(false, Duration.ZERO, LIMIT, 0)).isZero();
        }

        @Test
        void gives0ForAnIncorrectAnswerEvenIfAStreakValueIsPassed() {
            assertThat(Scoring.points(false, Duration.ZERO, LIMIT, 6)).isZero();
            assertThat(Scoring.points(false, LIMIT, LIMIT, 1)).isZero();
        }
    }

    @Nested
    class FR13StreakBonus {

        @Test
        void givesNoBonusForTheFirstCorrectAnswer() {
            assertThat(correct(0, 1)).isEqualTo(1000);
        }

        @Test
        void givesPlus100ForTheSecondCorrectAnswerInARow() {
            assertThat(correct(0, 2)).isEqualTo(1100);
        }

        @Test
        void growsBy100ForEveryExtraCorrectAnswerInARow() {
            assertThat(java.util.List.of(1, 2, 3, 4, 5, 6)).extracting(streak -> correct(0, streak))
                    .containsExactly(1000, 1100, 1200, 1300, 1400, 1500);
        }

        @Test
        void capsTheBonusAtPlus500() {
            assertThat(correct(0, 6)).isEqualTo(1500);
            assertThat(correct(0, 7)).isEqualTo(1500);
            assertThat(correct(0, 50)).isEqualTo(1500);
        }

        @Test
        void addsTheBonusOnTopOfTheSpeedPoints() {
            assertThat(correct(5_000, 3)).isEqualTo(750 + 200);
            assertThat(correct(LIMIT.toMillis(), 6)).isEqualTo(500 + 500);
        }
    }
}
