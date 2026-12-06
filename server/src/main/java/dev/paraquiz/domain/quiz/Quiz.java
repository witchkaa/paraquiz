package dev.paraquiz.domain.quiz;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * A stored quiz (FR-1..FR-3). Immutable: a running game keeps the exact quiz it started with even if the teacher edits
 * the file afterwards.
 *
 * @param id stable identifier
 * @param title display title
 * @param questions 1..50 questions (copied, immutable)
 * @param createdAt creation time
 */
public record Quiz(String id, String title, List<Question> questions, Instant createdAt) {

    public static final int MIN_QUESTIONS = 1;
    public static final int MAX_QUESTIONS = 50;

    public Quiz {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(createdAt, "createdAt");
        questions = List.copyOf(Objects.requireNonNull(questions, "questions"));
        if (questions.size() < MIN_QUESTIONS || questions.size() > MAX_QUESTIONS) {
            throw new IllegalArgumentException("a quiz needs 1..50 questions, got " + questions.size());
        }
    }
}
