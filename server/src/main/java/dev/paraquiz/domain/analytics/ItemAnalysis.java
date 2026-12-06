package dev.paraquiz.domain.analytics;

import dev.paraquiz.domain.quiz.Question;
import dev.paraquiz.domain.view.GameAnalytics;
import dev.paraquiz.domain.view.QuestionAnalytics;
import dev.paraquiz.domain.view.QuestionFlag;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;

/**
 * Classical test theory item analysis of a finished game (FR-18, ADR-0013).
 *
 * <p>Notation: {@code N} participants, {@code k} questions, {@code x_ij = 1} if participant {@code i} answered question
 * {@code j} correctly (no answer counts as wrong), {@code total_i = sum_j x_ij}.
 *
 * <ul>
 *   <li>difficulty {@code p_j = sum_i x_ij / N}
 *   <li>discrimination {@code D_j = p(upper) - p(lower)}, groups = top / bottom {@code g = max(1, round(0.27 N))} by
 *       total (ties by playerId). Groups use correct counts, not points: points include speed, we measure knowledge.
 *   <li>point-biserial: Pearson r between {@code x_ij} and the rest score {@code total_i - x_ij}
 *   <li>KR-20 with the population variance of totals
 * </ul>
 *
 * <p>Why integer sums: variances and covariances are computed from exact {@code long} sums ({@code N*Sxy - Sx*Sy}), so
 * "zero variance" is detected exactly (no epsilon) and the result does not depend on the order of the input list.
 */
public final class ItemAnalysis {

    /** Participants needed before the numbers are considered meaningful. */
    public static final int RELIABLE_SAMPLE = 10;

    private static final double GROUP_FRACTION = 0.27;
    private static final double TOO_EASY_ABOVE = 0.9;
    private static final double TOO_HARD_BELOW = 0.2;
    private static final double LOW_DISCRIMINATION_BELOW = 0.2;

    /** One answer: the picked choice and the compensated server-measured time. */
    public record Response(int choiceIndex, long responseTimeMs) {}

    /** One player who stayed in the game until the end; {@code responsesByQuestion} omits unanswered questions. */
    public record Participant(String playerId, Map<Integer, Response> responsesByQuestion) {
        public Participant {
            Objects.requireNonNull(playerId, "playerId");
            responsesByQuestion = Map.copyOf(responsesByQuestion);
        }
    }

    private ItemAnalysis() {}

    public static GameAnalytics analyze(List<Question> questions, List<Participant> participants) {
        return new Analysis(questions, participants).run();
    }

    /** Working state of one analysis: the participants sorted once, their totals and the two groups. */
    private static final class Analysis {

        private final List<Question> questions;
        private final List<Participant> ranked;
        private final int[] totals;
        private final int n;
        private final int k;
        private final List<Participant> upper;
        private final List<Participant> lower;

        Analysis(List<Question> questions, List<Participant> participants) {
            this.questions = List.copyOf(questions);
            this.n = participants.size();
            this.k = questions.size();
            this.ranked = participants.stream()
                    .sorted(Comparator.comparingInt(this::total).reversed().thenComparing(Participant::playerId))
                    .toList();
            this.totals = ranked.stream().mapToInt(this::total).toArray();
            int g = n == 0 ? 0 : Math.min(n, Math.max(1, (int) Math.round(GROUP_FRACTION * n)));
            this.upper = ranked.subList(0, g);
            this.lower = ranked.subList(n - g, n);
        }

        GameAnalytics run() {
            List<QuestionAnalytics> perQuestion = IntStream.range(0, k).mapToObj(this::question).toList();
            return new GameAnalytics(n, n >= RELIABLE_SAMPLE, meanCorrectRate(), kr20(), perQuestion);
        }

        private int total(Participant participant) {
            return (int) IntStream.range(0, k).filter(j -> correct(participant, j)).count();
        }

        private boolean correct(Participant participant, int j) {
            Response response = participant.responsesByQuestion().get(j);
            return response != null && response.choiceIndex() == questions.get(j).correctIndex();
        }

        private int x(int i, int j) {
            return correct(ranked.get(i), j) ? 1 : 0;
        }

        private QuestionAnalytics question(int j) {
            Question question = questions.get(j);
            int correctCount = IntStream.range(0, n).map(i -> x(i, j)).sum();
            Double difficulty = n == 0 ? null : (double) correctCount / n;
            Double discrimination = discrimination(j);
            List<Integer> choiceCounts = choiceCounts(ranked, j);
            List<Integer> upperCounts = choiceCounts(upper, j);
            List<Integer> lowerCounts = choiceCounts(lower, j);
            int responses = (int) ranked.stream().filter(p -> p.responsesByQuestion().containsKey(j)).count();
            return new QuestionAnalytics(
                    j,
                    question.text(),
                    question.choices(),
                    question.correctIndex(),
                    responses,
                    difficulty,
                    discrimination,
                    pointBiserial(j),
                    choiceCounts,
                    upperCounts,
                    lowerCounts,
                    n < 2 ? null : upper.size(),
                    meanCorrectTimeMs(j),
                    flags(question, difficulty, discrimination, upperCounts, lowerCounts));
        }

        private Double discrimination(int j) {
            if (n < 2) {
                return null;
            }
            int g = upper.size();
            long upperCorrect = upper.stream().filter(p -> correct(p, j)).count();
            long lowerCorrect = lower.stream().filter(p -> correct(p, j)).count();
            return (double) upperCorrect / g - (double) lowerCorrect / g;
        }

        /** Pearson r between x_j and the rest score, from exact integer sums. */
        private Double pointBiserial(int j) {
            if (n < 2) {
                return null;
            }
            long sx = 0;
            long sy = 0;
            long sxx = 0;
            long syy = 0;
            long sxy = 0;
            for (int i = 0; i < n; i++) {
                long xi = x(i, j);
                long yi = totals[i] - xi;
                sx += xi;
                sy += yi;
                sxx += xi * xi;
                syy += yi * yi;
                sxy += xi * yi;
            }
            long varX = n * sxx - sx * sx; // N^2 * population variance
            long varY = n * syy - sy * sy;
            if (varX == 0 || varY == 0) {
                return null;
            }
            long cov = n * sxy - sx * sy;
            return cov / Math.sqrt((double) varX * varY);
        }

        private Double kr20() {
            if (k < 2 || n == 0) {
                return null;
            }
            long sumT = 0;
            long sumTT = 0;
            for (int t : totals) {
                sumT += t;
                sumTT += (long) t * t;
            }
            long varTotal = n * sumTT - sumT * sumT; // N^2 * population variance
            if (varTotal == 0) {
                return null;
            }
            long sumPq = 0; // N^2 * sum_j p_j (1 - p_j)
            for (int j = 0; j < k; j++) {
                int jj = j;
                long c = IntStream.range(0, n).map(i -> x(i, jj)).sum();
                sumPq += c * (n - c);
            }
            return ((double) k / (k - 1)) * (1 - (double) sumPq / varTotal);
        }

        private Double meanCorrectRate() {
            if (n == 0 || k == 0) {
                return null;
            }
            long sum = 0;
            for (int t : totals) {
                sum += t;
            }
            return (double) sum / ((long) n * k);
        }

        private Double meanCorrectTimeMs(int j) {
            long[] times = ranked.stream()
                    .filter(p -> correct(p, j))
                    .mapToLong(p -> p.responsesByQuestion().get(j).responseTimeMs())
                    .toArray();
            if (times.length == 0) {
                return null;
            }
            long sum = 0;
            for (long t : times) {
                sum += t;
            }
            return (double) sum / times.length;
        }

        private List<Integer> choiceCounts(List<Participant> group, int j) {
            int[] counts = new int[questions.get(j).choices().size()];
            for (Participant participant : group) {
                Response response = participant.responsesByQuestion().get(j);
                if (response != null && response.choiceIndex() >= 0 && response.choiceIndex() < counts.length) {
                    counts[response.choiceIndex()]++;
                }
            }
            return IntStream.of(counts).boxed().toList();
        }

        private static List<QuestionFlag> flags(
                Question question,
                Double difficulty,
                Double discrimination,
                List<Integer> upperCounts,
                List<Integer> lowerCounts) {
            List<QuestionFlag> flags = new ArrayList<>();
            if (difficulty != null && difficulty > TOO_EASY_ABOVE) {
                flags.add(QuestionFlag.TOO_EASY);
            }
            if (difficulty != null && difficulty < TOO_HARD_BELOW) {
                flags.add(QuestionFlag.TOO_HARD);
            }
            if (discrimination != null && discrimination >= 0 && discrimination < LOW_DISCRIMINATION_BELOW) {
                flags.add(QuestionFlag.LOW_DISCRIMINATION);
            }
            if (discrimination != null && discrimination < 0) {
                flags.add(QuestionFlag.NEGATIVE_DISCRIMINATION);
            }
            boolean strongDistractor = IntStream.range(0, upperCounts.size())
                    .filter(c -> c != question.correctIndex())
                    .anyMatch(c -> upperCounts.get(c) > lowerCounts.get(c));
            if (strongDistractor) {
                flags.add(QuestionFlag.STRONG_DISTRACTOR);
            }
            return flags;
        }
    }
}
