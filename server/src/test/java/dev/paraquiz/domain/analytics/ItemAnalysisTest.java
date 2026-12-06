package dev.paraquiz.domain.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import dev.paraquiz.domain.analytics.ItemAnalysis.Participant;
import dev.paraquiz.domain.analytics.ItemAnalysis.Response;
import dev.paraquiz.domain.quiz.Question;
import dev.paraquiz.domain.view.GameAnalytics;
import dev.paraquiz.domain.view.QuestionAnalytics;
import dev.paraquiz.domain.view.QuestionFlag;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * ADR-0013 item analysis. Every expected number below is computed by hand; the calculation sits next to it.
 *
 * <p>Conventions: x_ij = 1 if participant i answered question j correctly; total_i = sum_j x_ij; groups are the top and
 * bottom g = max(1, round(0.27 N)) participants by total (desc), ties broken by playerId (asc). Participant response times
 * are 1000 ms * (their number) unless stated otherwise.
 */
class ItemAnalysisTest {

    private static final double EPS = 1e-9;
    private static final double EPS_IRRATIONAL = 1e-5; // for values rounded to 6 digits in the comments

    // ---- fixture helpers -------------------------------------------------------------------------------------------

    private static Question question(int index, int correct, int choices) {
        List<String> texts = IntStream.range(0, choices).mapToObj(c -> "choice " + c).toList();
        return new Question("Question " + index + "?", texts, correct, 10);
    }

    /** All questions have 2 choices and the correct answer is index 0. */
    private static List<Question> binaryQuestions(int count) {
        return IntStream.range(0, count).mapToObj(j -> question(j, 0, 2)).toList();
    }

    /** {@code null} = no answer. Every response takes {@code timeMs}. */
    private static Participant participant(String id, long timeMs, Integer... choices) {
        Map<Integer, Response> responses = new HashMap<>();
        for (int j = 0; j < choices.length; j++) {
            if (choices[j] != null) {
                responses.put(j, new Response(choices[j], timeMs));
            }
        }
        return new Participant(id, responses);
    }

    private static Participant p(int number, Integer... choices) {
        return participant("p%02d".formatted(number), number * 1000L, choices);
    }

    private static QuestionAnalytics q(GameAnalytics analytics, int index) {
        return analytics.questions().get(index);
    }

    // ---- fixtures --------------------------------------------------------------------------------------------------

    /**
     * Guttman-perfect test, 4 participants, 3 binary questions (correct = 0).
     *
     * <pre>
     *          Q0 Q1 Q2 total
     *   p01     1  1  1   3
     *   p02     1  1  0   2
     *   p03     1  0  0   1
     *   p04     0  0  0   0
     * </pre>
     */
    private static List<Participant> perfectItems() {
        return List.of(p(1, 0, 0, 0), p(2, 0, 0, 1), p(3, 0, 1, 1), p(4, 1, 1, 1));
    }

    @Nested
    class PerfectlyDiscriminatingItems {

        private final GameAnalytics a = ItemAnalysis.analyze(binaryQuestions(3), perfectItems());

        @Test
        void testLevelNumbers() {
            // N = 4, k = 3, not reliable (N < 10)
            assertThat(a.participants()).isEqualTo(4);
            assertThat(a.reliableSample()).isFalse();
            // meanCorrectRate = mean(3/3, 2/3, 1/3, 0/3) = (6 / 3) / 4 = 0.5
            assertThat(a.meanCorrectRate()).isCloseTo(0.5, within(EPS));
            // p = (3/4, 2/4, 1/4); sum p(1-p) = 0.1875 + 0.25 + 0.1875 = 0.625
            // totals (3,2,1,0): mean 1.5, population var = (2.25 + 0.25 + 0.25 + 2.25) / 4 = 1.25
            // KR-20 = (3/2) * (1 - 0.625 / 1.25) = 1.5 * 0.5 = 0.75
            assertThat(a.kr20()).isCloseTo(0.75, within(EPS));
            assertThat(a.questions()).hasSize(3);
        }

        @Test
        void difficulty() {
            // Q0: 3/4 = 0.75, Q1: 2/4 = 0.5, Q2: 1/4 = 0.25
            assertThat(q(a, 0).difficulty()).isCloseTo(0.75, within(EPS));
            assertThat(q(a, 1).difficulty()).isCloseTo(0.5, within(EPS));
            assertThat(q(a, 2).difficulty()).isCloseTo(0.25, within(EPS));
        }

        @Test
        void discriminationUsesGroupsOfOne() {
            // g = max(1, round(0.27 * 4)) = max(1, round(1.08)) = 1 -> upper = [p01], lower = [p04]
            // every question: D = 1/1 - 0/1 = 1
            for (int j = 0; j < 3; j++) {
                assertThat(q(a, j).discrimination()).as("D of Q%d", j).isCloseTo(1.0, within(EPS));
            }
        }

        @Test
        void pointBiserialIsCorrelationWithTheRestScore() {
            // Q0: x = (1,1,1,0), rest = total - x = (2,1,0,0); means 0.75 and 0.75
            //   cov = 0.25*1.25 + 0.25*0.25 + 0.25*(-0.75) + (-0.75)(-0.75) = 0.75
            //   var_x = 3*0.0625 + 0.5625 = 0.75, var_r = 1.5625 + 0.0625 + 0.5625 + 0.5625 = 2.75
            //   r = 0.75 / sqrt(0.75 * 2.75) = 0.75 / 1.436141 = 0.522233
            assertThat(q(a, 0).pointBiserial()).isCloseTo(0.522233, within(EPS_IRRATIONAL));
            // Q1: x = (1,1,0,0), rest = (2,1,1,0): cov = 0.5 + 0 + 0 + 0.5 = 1, var_x = 1, var_r = 2 -> 1 / sqrt(2) = 0.707107
            assertThat(q(a, 1).pointBiserial()).isCloseTo(0.707107, within(EPS_IRRATIONAL));
            // Q2: x = (1,0,0,0), rest = (2,2,1,0): cov = 0.75, var_x = 0.75, var_r = 2.75 -> 0.522233
            assertThat(q(a, 2).pointBiserial()).isCloseTo(0.522233, within(EPS_IRRATIONAL));
        }

        @Test
        void choiceCountsAndGroupCounts() {
            // Q0: p01..p03 chose 0, p04 chose 1
            assertThat(q(a, 0).choiceCounts()).containsExactly(3, 1);
            assertThat(q(a, 0).upperChoiceCounts()).containsExactly(1, 0);
            assertThat(q(a, 0).lowerChoiceCounts()).containsExactly(0, 1);
            // Q1: p01, p02 chose 0, p03, p04 chose 1
            assertThat(q(a, 1).choiceCounts()).containsExactly(2, 2);
            assertThat(q(a, 1).upperChoiceCounts()).containsExactly(1, 0);
            assertThat(q(a, 1).lowerChoiceCounts()).containsExactly(0, 1);
            // Q2: p01 chose 0, the other three chose 1
            assertThat(q(a, 2).choiceCounts()).containsExactly(1, 3);
            assertThat(q(a, 2).upperChoiceCounts()).containsExactly(1, 0);
            assertThat(q(a, 2).lowerChoiceCounts()).containsExactly(0, 1);
            assertThat(IntStream.range(0, 3).map(j -> q(a, j).responses())).containsExactly(4, 4, 4);
        }

        @Test
        void meanCorrectTime() {
            // response time = 1000 ms * participant number
            // Q0 correct: p01, p02, p03 -> (1000 + 2000 + 3000) / 3 = 2000
            assertThat(q(a, 0).meanCorrectTimeMs()).isCloseTo(2000.0, within(EPS));
            // Q1 correct: p01, p02 -> 1500
            assertThat(q(a, 1).meanCorrectTimeMs()).isCloseTo(1500.0, within(EPS));
            // Q2 correct: p01 -> 1000
            assertThat(q(a, 2).meanCorrectTimeMs()).isCloseTo(1000.0, within(EPS));
        }

        @Test
        void healthyItemsRaiseNoFlags() {
            // p in {0.75, 0.5, 0.25} is neither > 0.9 nor < 0.2; D = 1; no wrong choice is picked more by the upper group
            for (int j = 0; j < 3; j++) {
                assertThat(q(a, j).flags()).as("flags of Q%d", j).isEmpty();
            }
        }

        @Test
        void carriesQuestionIdentity() {
            assertThat(q(a, 1).questionIndex()).isEqualTo(1);
            assertThat(q(a, 1).text()).isEqualTo("Question 1?");
            assertThat(q(a, 1).correctIndex()).isZero();
        }

        @Test
        void isIndependentOfTheOrderOfTheParticipantList() {
            List<Participant> reversed = new ArrayList<>(perfectItems());
            Collections.reverse(reversed);
            assertThat(ItemAnalysis.analyze(binaryQuestions(3), reversed)).isEqualTo(a);
        }
    }

    /**
     * Q2 has a wrong key: the strong students chose index 1 but the key says 0. Q0 and Q1 are good items.
     *
     * <pre>
     *   choices      Q0 Q1 Q2   correct?   total
     *   a  (0,0,1)    ✓  ✓  ✗              2
     *   b  (0,0,1)    ✓  ✓  ✗              2
     *   c  (1,1,0)    ✗  ✗  ✓              1
     *   d  (1,1,0)    ✗  ✗  ✓              1
     * </pre>
     */
    @Nested
    class NegativelyDiscriminatingItemWithAWrongKey {

        private final List<Participant> participants =
                List.of(participant("a", 1000, 0, 0, 1), participant("b", 2000, 0, 0, 1),
                        participant("c", 3000, 1, 1, 0), participant("d", 4000, 1, 1, 0));
        private final GameAnalytics a = ItemAnalysis.analyze(binaryQuestions(3), participants);

        @Test
        void groupsBreakTiesByPlayerId() {
            // totals (2,2,1,1); sorted desc then id asc = a, b, c, d; g = round(1.08) = 1 -> upper = a, lower = d
            assertThat(q(a, 2).upperChoiceCounts()).containsExactly(0, 1); // a chose 1
            assertThat(q(a, 2).lowerChoiceCounts()).containsExactly(1, 0); // d chose 0
            assertThat(q(a, 0).upperChoiceCounts()).containsExactly(1, 0);
            assertThat(q(a, 0).lowerChoiceCounts()).containsExactly(0, 1);
        }

        @Test
        void discriminationIsNegativeForTheMiskeyedQuestion() {
            // Q2: upper correct 0/1 - lower correct 1/1 = -1; Q0 and Q1: 1/1 - 0/1 = 1
            assertThat(q(a, 2).discrimination()).isCloseTo(-1.0, within(EPS));
            assertThat(q(a, 0).discrimination()).isCloseTo(1.0, within(EPS));
            assertThat(q(a, 1).discrimination()).isCloseTo(1.0, within(EPS));
        }

        @Test
        void pointBiserialIsMinusOneForTheMiskeyedQuestion() {
            // Q2: x = (0,0,1,1), rest = total - x = (2,2,0,0); means 0.5 and 1
            //   cov = (-0.5)(1) + (-0.5)(1) + (0.5)(-1) + (0.5)(-1) = -2; var_x = 1; var_r = 4 -> -2 / sqrt(4) = -1
            assertThat(q(a, 2).pointBiserial()).isCloseTo(-1.0, within(EPS));
        }

        @Test
        void pointBiserialIsNullWhenTheRestScoreHasNoVariance() {
            // Q0: x = (1,1,0,0), rest = total - x = (1,1,1,1) -> var_r = 0 -> null. Same for Q1.
            assertThat(q(a, 0).pointBiserial()).isNull();
            assertThat(q(a, 1).pointBiserial()).isNull();
        }

        @Test
        void flagsNegativeDiscriminationAndStrongDistractorInThatOrder() {
            // Q2: p = 0.5 (neither easy nor hard); D = -1 < 0 -> NEGATIVE_DISCRIMINATION, not LOW_DISCRIMINATION;
            // wrong choice 1: upper count 1 > lower count 0 -> STRONG_DISTRACTOR
            assertThat(q(a, 2).flags()).containsExactly(QuestionFlag.NEGATIVE_DISCRIMINATION, QuestionFlag.STRONG_DISTRACTOR);
            assertThat(q(a, 0).flags()).isEmpty();
            assertThat(q(a, 1).flags()).isEmpty();
        }

        @Test
        void kr20CanBeNegativeForAnInconsistentTest() {
            // p = (0.5, 0.5, 0.5): sum p(1-p) = 0.75; totals (2,2,1,1): mean 1.5, population var = 0.25
            // KR-20 = (3/2) * (1 - 0.75 / 0.25) = 1.5 * (1 - 3) = -3
            assertThat(a.kr20()).isCloseTo(-3.0, within(EPS));
            // meanCorrectRate = (6 / 3) / 4 = 0.5
            assertThat(a.meanCorrectRate()).isCloseTo(0.5, within(EPS));
        }

        @Test
        void meanCorrectTimeOfTheMiskeyedQuestionUsesThoseWhoMatchedTheKey() {
            // Q2 "correct" = c, d at 3000 and 4000 ms -> 3500; Q0 correct = a, b -> 1500
            assertThat(q(a, 2).meanCorrectTimeMs()).isCloseTo(3500.0, within(EPS));
            assertThat(q(a, 0).meanCorrectTimeMs()).isCloseTo(1500.0, within(EPS));
        }

        @Test
        void sameResultWhateverTheInputOrder() {
            List<Participant> reversed = new ArrayList<>(participants);
            Collections.reverse(reversed);
            assertThat(ItemAnalysis.analyze(binaryQuestions(3), reversed)).isEqualTo(a);
        }
    }

    @Nested
    class TooFewParticipants {

        @Test
        void aSingleParticipant() {
            // solo: Q0 correct (choice 0) at 1500 ms, Q1 wrong (choice 1). N = 1, k = 2.
            Participant solo = participant("solo", 1500, 0, 1);
            GameAnalytics a = ItemAnalysis.analyze(binaryQuestions(2), List.of(solo));

            assertThat(a.participants()).isEqualTo(1);
            assertThat(a.reliableSample()).isFalse();
            // meanCorrectRate = (1/2) / 1 = 0.5
            assertThat(a.meanCorrectRate()).isCloseTo(0.5, within(EPS));
            // var(total) = 0 for a single participant -> KR-20 null
            assertThat(a.kr20()).isNull();

            // difficulty: Q0 = 1/1, Q1 = 0/1
            assertThat(q(a, 0).difficulty()).isCloseTo(1.0, within(EPS));
            assertThat(q(a, 1).difficulty()).isCloseTo(0.0, within(EPS));
            // N < 2 -> discrimination and point-biserial are null
            for (int j = 0; j < 2; j++) {
                assertThat(q(a, j).discrimination()).as("D of Q%d", j).isNull();
                assertThat(q(a, j).pointBiserial()).as("r of Q%d", j).isNull();
            }
            assertThat(q(a, 0).choiceCounts()).containsExactly(1, 0);
            assertThat(q(a, 1).choiceCounts()).containsExactly(0, 1);
            assertThat(q(a, 0).meanCorrectTimeMs()).isCloseTo(1500.0, within(EPS));
            assertThat(q(a, 1).meanCorrectTimeMs()).isNull();
            // p = 1 > 0.9 -> TOO_EASY; p = 0 < 0.2 -> TOO_HARD; D is null so no discrimination flags
            assertThat(q(a, 0).flags()).containsExactly(QuestionFlag.TOO_EASY);
            assertThat(q(a, 1).flags()).containsExactly(QuestionFlag.TOO_HARD);
        }

        @Test
        void noParticipantsAtAll() {
            GameAnalytics a = ItemAnalysis.analyze(binaryQuestions(2), List.of());

            assertThat(a.participants()).isZero();
            assertThat(a.reliableSample()).isFalse();
            assertThat(a.meanCorrectRate()).isNull();
            assertThat(a.kr20()).isNull();
            assertThat(a.questions()).hasSize(2);
            for (QuestionAnalytics question : a.questions()) {
                assertThat(question.difficulty()).isNull();
                assertThat(question.discrimination()).isNull();
                assertThat(question.pointBiserial()).isNull();
                assertThat(question.responses()).isZero();
                assertThat(question.choiceCounts()).containsExactly(0, 0);
                assertThat(question.upperChoiceCounts()).containsExactly(0, 0);
                assertThat(question.lowerChoiceCounts()).containsExactly(0, 0);
                assertThat(question.meanCorrectTimeMs()).isNull();
                assertThat(question.flags()).isEmpty();
            }
        }
    }

    @Nested
    class ZeroVariance {

        @Test
        void everyoneCorrectGivesNullKr20NullPointBiserialAndZeroDiscrimination() {
            // 4 participants, 2 questions, all answers correct: totals (2,2,2,2) -> var = 0
            List<Participant> all = List.of(p(1, 0, 0), p(2, 0, 0), p(3, 0, 0), p(4, 0, 0));
            GameAnalytics a = ItemAnalysis.analyze(binaryQuestions(2), all);

            assertThat(a.kr20()).isNull();
            assertThat(a.meanCorrectRate()).isCloseTo(1.0, within(EPS));
            for (int j = 0; j < 2; j++) {
                // p = 4/4 = 1; x constant -> var_x = 0 -> r null; g = 1: D = 1/1 - 1/1 = 0
                assertThat(q(a, j).difficulty()).isCloseTo(1.0, within(EPS));
                assertThat(q(a, j).pointBiserial()).isNull();
                assertThat(q(a, j).discrimination()).isCloseTo(0.0, within(EPS));
                // p = 1 > 0.9 -> TOO_EASY; 0 <= D < 0.2 -> LOW_DISCRIMINATION
                assertThat(q(a, j).flags()).containsExactly(QuestionFlag.TOO_EASY, QuestionFlag.LOW_DISCRIMINATION);
            }
        }

        @Test
        void everyoneWrongGivesNullKr20TooHardAndLowDiscrimination() {
            List<Participant> all = List.of(p(1, 1, 1), p(2, 1, 1), p(3, 1, 1), p(4, 1, 1));
            GameAnalytics a = ItemAnalysis.analyze(binaryQuestions(2), all);

            assertThat(a.kr20()).isNull();
            assertThat(a.meanCorrectRate()).isCloseTo(0.0, within(EPS));
            for (int j = 0; j < 2; j++) {
                assertThat(q(a, j).difficulty()).isCloseTo(0.0, within(EPS));
                assertThat(q(a, j).pointBiserial()).isNull();
                assertThat(q(a, j).discrimination()).isCloseTo(0.0, within(EPS));
                assertThat(q(a, j).meanCorrectTimeMs()).isNull();
                // upper count of wrong choice 1 (1) equals lower count (1): not a strong distractor
                assertThat(q(a, j).flags()).containsExactly(QuestionFlag.TOO_HARD, QuestionFlag.LOW_DISCRIMINATION);
            }
        }

        @Test
        void aSingleQuestionQuizHasNoKr20() {
            // k = 1 -> k/(k-1) undefined -> null, even though totals vary: p01 correct, p02 and p03 wrong
            List<Participant> three = List.of(p(1, 0), p(2, 1), p(3, 1));
            GameAnalytics a = ItemAnalysis.analyze(binaryQuestions(1), three);

            assertThat(a.kr20()).isNull();
            // meanCorrectRate = (1/1 + 0 + 0) / 3 = 1/3
            assertThat(a.meanCorrectRate()).isCloseTo(1.0 / 3.0, within(EPS));
            // p = 1/3; rest score = total - x = (0,0,0) -> var_r = 0 -> r null
            assertThat(q(a, 0).difficulty()).isCloseTo(1.0 / 3.0, within(EPS));
            assertThat(q(a, 0).pointBiserial()).isNull();
            // g = max(1, round(0.81)) = 1: upper = p01 (correct), lower = p03 (wrong) -> D = 1
            assertThat(q(a, 0).discrimination()).isCloseTo(1.0, within(EPS));
        }
    }

    /**
     * Q0 has 4 choices, key = 2. The best student (p01) picked distractor 1.
     *
     * <pre>
     *   choices        Q0 Q1 Q2   total
     *   p01 (1,0,0)    ✗  ✓  ✓     2
     *   p02 (2,0,1)    ✓  ✓  ✗     2
     *   p03 (3,1,0)    ✗  ✗  ✓     1
     *   p04 (3,1,1)    ✗  ✗  ✗     0
     * </pre>
     */
    @Nested
    class StrongDistractor {

        private final List<Question> questions = List.of(question(0, 2, 4), question(1, 0, 2), question(2, 0, 2));
        private final List<Participant> participants =
                List.of(p(1, 1, 0, 0), p(2, 2, 0, 1), p(3, 3, 1, 0), p(4, 3, 1, 1));
        private final GameAnalytics a = ItemAnalysis.analyze(questions, participants);

        @Test
        void distractorCountsAreSizedToTheQuestionsChoices() {
            // totals (2,2,1,0); sorted p01, p02, p03, p04; g = 1 -> upper = p01, lower = p04
            // Q0 choices: p01 -> 1, p02 -> 2, p03 -> 3, p04 -> 3
            assertThat(q(a, 0).choiceCounts()).containsExactly(0, 1, 1, 2);
            assertThat(q(a, 0).upperChoiceCounts()).containsExactly(0, 1, 0, 0);
            assertThat(q(a, 0).lowerChoiceCounts()).containsExactly(0, 0, 0, 1);
            assertThat(q(a, 1).choiceCounts()).hasSize(2);
        }

        @Test
        void flagsLowDiscriminationThenStrongDistractor() {
            // Q0: p = 1/4 = 0.25 (not < 0.2); D = 0/1 - 0/1 = 0 -> LOW_DISCRIMINATION (0 <= D < 0.2);
            // wrong choice 1: upper 1 > lower 0 -> STRONG_DISTRACTOR; wrong choice 3: upper 0 < lower 1 -> not
            assertThat(q(a, 0).difficulty()).isCloseTo(0.25, within(EPS));
            assertThat(q(a, 0).discrimination()).isCloseTo(0.0, within(EPS));
            assertThat(q(a, 0).flags()).containsExactly(QuestionFlag.LOW_DISCRIMINATION, QuestionFlag.STRONG_DISTRACTOR);
        }

        @Test
        void otherQuestionsStayUnflagged() {
            // Q1: p = 2/4, upper correct, lower wrong -> D = 1; wrong choice 1: upper 0, lower 1 -> no distractor
            // Q2: p = 2/4, D = 1 - 0 = 1; wrong choice 1: upper (p01 chose 0) 0, lower (p04 chose 1) 1 -> no distractor
            assertThat(q(a, 1).discrimination()).isCloseTo(1.0, within(EPS));
            assertThat(q(a, 2).discrimination()).isCloseTo(1.0, within(EPS));
            assertThat(q(a, 1).flags()).isEmpty();
            assertThat(q(a, 2).flags()).isEmpty();
        }

        @Test
        void pointBiserial() {
            // Q0: x = (0,1,0,0), rest = (2,1,1,0); means 0.25 and 1; cov = (-0.25)(1) + 0.75*0 + (-0.25)*0 + (-0.25)(-1) = 0 -> r = 0
            assertThat(q(a, 0).pointBiserial()).isCloseTo(0.0, within(EPS));
            // Q1: x = (1,1,0,0), rest = (1,1,1,0); means 0.5 and 0.75; cov = 0.125 + 0.125 - 0.125 + 0.375 = 0.5
            //   var_x = 1, var_r = 3*0.0625 + 0.5625 = 0.75 -> 0.5 / sqrt(0.75) = 0.577350
            assertThat(q(a, 1).pointBiserial()).isCloseTo(0.577350, within(EPS_IRRATIONAL));
            // Q2: x = (1,0,1,0), rest = (1,2,0,0); means 0.5 and 0.75; cov = 0.125 - 0.625 - 0.375 + 0.375 = -0.5
            //   var_x = 1, var_r = 0.0625 + 1.5625 + 0.5625 + 0.5625 = 2.75 -> -0.5 / sqrt(2.75) = -0.301511
            assertThat(q(a, 2).pointBiserial()).isCloseTo(-0.301511, within(EPS_IRRATIONAL));
        }

        @Test
        void kr20() {
            // p = (0.25, 0.5, 0.5): sum p(1-p) = 0.1875 + 0.25 + 0.25 = 0.6875
            // totals (2,2,1,0): mean 1.25, population var = (0.5625 + 0.5625 + 0.0625 + 1.5625) / 4 = 0.6875
            // KR-20 = (3/2) * (1 - 0.6875 / 0.6875) = 0
            assertThat(a.kr20()).isCloseTo(0.0, within(EPS));
            // meanCorrectRate = (2 + 2 + 1 + 0) / (4 * 3) = 5/12
            assertThat(a.meanCorrectRate()).isCloseTo(5.0 / 12.0, within(EPS));
        }

        @Test
        void meanCorrectTime() {
            // Q0 correct: only p02 at 2000 ms
            assertThat(q(a, 0).meanCorrectTimeMs()).isCloseTo(2000.0, within(EPS));
        }
    }

    /**
     * N = 10: reliable sample, g = round(2.7) = 3, partial answers (p07..p10 skip Q0).
     *
     * <pre>
     *        Q0 Q1 total        Q0: p01..p06 correct, p07..p10 no answer
     *   p01   1  1   2          Q1: p01..p03 correct (choice 0), p04..p10 chose 1
     *   p02   1  1   2
     *   p03   1  1   2          sorted: p01 p02 p03 | p04 p05 p06 p07 | p08 p09 p10
     *   p04   1  0   1          upper = p01..p03, lower = p08..p10 (p07 is in neither group)
     *   p05   1  0   1
     *   p06   1  0   1
     *   p07..p10  0  0   0
     * </pre>
     */
    @Nested
    class ReliableSampleOfTen {

        private final List<Participant> participants = new ArrayList<>();

        {
            for (int i = 1; i <= 6; i++) {
                participants.add(p(i, 0, i <= 3 ? 0 : 1));
            }
            for (int i = 7; i <= 10; i++) {
                participants.add(p(i, null, 1));
            }
        }

        private final GameAnalytics a = ItemAnalysis.analyze(binaryQuestions(2), participants);

        @Test
        void testLevelNumbers() {
            assertThat(a.participants()).isEqualTo(10);
            assertThat(a.reliableSample()).isTrue();
            // meanCorrectRate = (3*(2/2) + 3*(1/2) + 4*0) / 10 = 4.5 / 10 = 0.45
            assertThat(a.meanCorrectRate()).isCloseTo(0.45, within(EPS));
            // p = (0.6, 0.3): sum p(1-p) = 0.24 + 0.21 = 0.45
            // totals: mean 0.9, E[t^2] = (3*4 + 3*1) / 10 = 1.5, population var = 1.5 - 0.81 = 0.69
            // KR-20 = (2/1) * (1 - 0.45 / 0.69) = 2 * 0.347826 = 0.695652
            assertThat(a.kr20()).isCloseTo(0.695652, within(EPS_IRRATIONAL));
        }

        @Test
        void difficultyDiscriminationAndFlagsForQ0() {
            // difficulty = 6/10 (unanswered counts as wrong); D = 3/3 - 0/3 = 1
            assertThat(q(a, 0).difficulty()).isCloseTo(0.6, within(EPS));
            assertThat(q(a, 0).discrimination()).isCloseTo(1.0, within(EPS));
            assertThat(q(a, 0).flags()).isEmpty();
        }

        @Test
        void difficultyDiscriminationAndFlagsForQ1() {
            // difficulty = 3/10 (not < 0.2); D = 3/3 - 0/3 = 1; wrong choice 1: upper 0 < lower 3
            assertThat(q(a, 1).difficulty()).isCloseTo(0.3, within(EPS));
            assertThat(q(a, 1).discrimination()).isCloseTo(1.0, within(EPS));
            assertThat(q(a, 1).flags()).isEmpty();
        }

        @Test
        void responsesCountOnlyAnsweringParticipants() {
            assertThat(q(a, 0).responses()).isEqualTo(6);
            assertThat(q(a, 1).responses()).isEqualTo(10);
        }

        @Test
        void choiceCountsAndGroupCounts() {
            assertThat(q(a, 0).choiceCounts()).containsExactly(6, 0);
            assertThat(q(a, 0).upperChoiceCounts()).containsExactly(3, 0);
            assertThat(q(a, 0).lowerChoiceCounts()).containsExactly(0, 0); // p08..p10 did not answer Q0
            assertThat(q(a, 1).choiceCounts()).containsExactly(3, 7);
            assertThat(q(a, 1).upperChoiceCounts()).containsExactly(3, 0);
            assertThat(q(a, 1).lowerChoiceCounts()).containsExactly(0, 3);
        }

        @Test
        void pointBiserial() {
            // Q0: x has six 1s (mean 0.6); rest = total - x = (1,1,1,0,0,0,0,0,0,0) (mean 0.3)
            //   sum(x*r) = 3 -> cov = 3 - 10*0.6*0.3 = 1.2; var_x = 10*0.6*0.4 = 2.4; var_r = 3 - 10*0.09 = 2.1
            //   r = 1.2 / sqrt(2.4 * 2.1) = 1.2 / 2.244994 = 0.534522
            assertThat(q(a, 0).pointBiserial()).isCloseTo(0.534522, within(EPS_IRRATIONAL));
            // Q1: x has three 1s (mean 0.3); rest = (1,1,1,1,1,1,0,0,0,0) (mean 0.6) -> same arithmetic -> 0.534522
            assertThat(q(a, 1).pointBiserial()).isCloseTo(0.534522, within(EPS_IRRATIONAL));
        }

        @Test
        void meanCorrectTime() {
            // Q0 correct: p01..p06 at 1000..6000 ms -> 21000 / 6 = 3500
            assertThat(q(a, 0).meanCorrectTimeMs()).isCloseTo(3500.0, within(EPS));
            // Q1 correct: p01..p03 -> (1000 + 2000 + 3000) / 3 = 2000
            assertThat(q(a, 1).meanCorrectTimeMs()).isCloseTo(2000.0, within(EPS));
        }
    }

    @Nested
    class FlagThresholds {

        private GameAnalytics singleQuestion(int participants, int correct) {
            List<Participant> list = new ArrayList<>();
            for (int i = 1; i <= participants; i++) {
                list.add(p(i, i <= correct ? 0 : 1));
            }
            return ItemAnalysis.analyze(binaryQuestions(1), list);
        }

        @Test
        void difficultyExactlyPointNineIsNotTooEasy() {
            // 9 of 10 -> p = 0.9, the rule is p > 0.9
            GameAnalytics a = singleQuestion(10, 9);
            assertThat(q(a, 0).difficulty()).isCloseTo(0.9, within(EPS));
            assertThat(q(a, 0).flags()).doesNotContain(QuestionFlag.TOO_EASY);
        }

        @Test
        void difficultyAbovePointNineIsTooEasy() {
            // 19 of 20 -> p = 0.95
            assertThat(q(singleQuestion(20, 19), 0).flags()).contains(QuestionFlag.TOO_EASY);
        }

        @Test
        void difficultyExactlyPointTwoIsNotTooHard() {
            // 1 of 5 -> p = 0.2, the rule is p < 0.2
            GameAnalytics a = singleQuestion(5, 1);
            assertThat(q(a, 0).difficulty()).isCloseTo(0.2, within(EPS));
            assertThat(q(a, 0).flags()).doesNotContain(QuestionFlag.TOO_HARD);
        }

        @Test
        void difficultyBelowPointTwoIsTooHard() {
            // 1 of 10 -> p = 0.1
            assertThat(q(singleQuestion(10, 1), 0).flags()).contains(QuestionFlag.TOO_HARD);
        }
    }

    @Test
    void reliableSampleThresholdIsTenParticipants() {
        List<Participant> nine = IntStream.rangeClosed(1, 9).mapToObj(i -> p(i, 0)).toList();
        List<Participant> ten = IntStream.rangeClosed(1, 10).mapToObj(i -> p(i, 0)).toList();
        assertThat(ItemAnalysis.analyze(binaryQuestions(1), nine).reliableSample()).isFalse();
        assertThat(ItemAnalysis.analyze(binaryQuestions(1), ten).reliableSample()).isTrue();
    }

    @Test
    void analysisIsDeterministic() {
        assertThat(ItemAnalysis.analyze(binaryQuestions(3), perfectItems()))
                .isEqualTo(ItemAnalysis.analyze(binaryQuestions(3), perfectItems()));
    }
}
