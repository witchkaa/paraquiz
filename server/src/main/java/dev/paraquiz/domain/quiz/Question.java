package dev.paraquiz.domain.quiz;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * One single-choice question (FR-2). The invariants live here, not only in the JSON Schema, because
 * {@code correctIndex < choices.size()} is a zod {@code refine} that JSON Schema cannot express (ADR-0014).
 *
 * @param text the question
 * @param choices 2..4 answer texts (copied, immutable)
 * @param correctIndex index into {@code choices}
 * @param timeLimitSec 5..120 seconds
 */
public record Question(String text, List<String> choices, int correctIndex, int timeLimitSec) {

    public static final int MIN_CHOICES = 2;
    public static final int MAX_CHOICES = 4;
    public static final int MIN_TIME_LIMIT_SEC = 5;
    public static final int MAX_TIME_LIMIT_SEC = 120;

    public Question {
        Objects.requireNonNull(text, "text");
        choices = List.copyOf(Objects.requireNonNull(choices, "choices"));
        if (choices.size() < MIN_CHOICES || choices.size() > MAX_CHOICES) {
            throw new IllegalArgumentException("a question needs 2..4 choices, got " + choices.size());
        }
        if (correctIndex < 0 || correctIndex >= choices.size()) {
            throw new IllegalArgumentException("correctIndex " + correctIndex + " does not point at a choice");
        }
        if (timeLimitSec < MIN_TIME_LIMIT_SEC || timeLimitSec > MAX_TIME_LIMIT_SEC) {
            throw new IllegalArgumentException("timeLimitSec must be 5..120, got " + timeLimitSec);
        }
    }

    /** {@link #timeLimitSec()} as a {@link Duration}, the unit the game rules work in. */
    public Duration timeLimit() {
        return Duration.ofSeconds(timeLimitSec);
    }
}
