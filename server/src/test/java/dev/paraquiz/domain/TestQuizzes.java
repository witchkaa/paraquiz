package dev.paraquiz.domain;

import dev.paraquiz.domain.quiz.Question;
import dev.paraquiz.domain.quiz.Quiz;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

/** Shared quiz fixtures. */
public final class TestQuizzes {

    /** The fake clock starts here: 1_700_000_000_000 ms since the epoch. */
    public static final long START_MS = 1_700_000_000_000L;

    public static final Instant START = Instant.ofEpochMilli(START_MS);
    public static final Instant CREATED_AT = Instant.parse("2026-12-06T00:00:00Z");

    private TestQuizzes() {}

    /**
     * 3 questions with different shapes so index mix-ups show up:
     * Q0: 4 choices, correct 1, 10 s; Q1: 2 choices, correct 0, 20 s; Q2: 3 choices, correct 2, 10 s.
     */
    public static Quiz sample() {
        return new Quiz(
                "quiz-1",
                "Sample quiz",
                List.of(
                        new Question("Q0?", List.of("a", "b", "c", "d"), 1, 10),
                        new Question("Q1?", List.of("yes", "no"), 0, 20),
                        new Question("Q2?", List.of("x", "y", "z"), 2, 10)),
                CREATED_AT);
    }

    /** Quiz with {@code count} questions, 4 choices each, correct answer is always index 0, 10 s each. */
    public static Quiz of(int count) {
        List<Question> questions = IntStream.range(0, count)
                .mapToObj(i -> new Question("Question " + i + "?", List.of("right", "wrong 1", "wrong 2", "wrong 3"), 0, 10))
                .toList();
        return new Quiz("quiz-" + count, "Quiz of " + count, questions, CREATED_AT);
    }
}
