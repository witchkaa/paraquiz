package dev.paraquiz.adapter.in.rest;

import dev.paraquiz.domain.quiz.Question;
import dev.paraquiz.domain.quiz.Quiz;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * REST bodies, field for field as {@code rest/quiz.json} and {@code rest/quiz-summary.json}. Separate records instead
 * of serialising the domain {@link Quiz}: the wire format of {@code createdAt} is a string, and the domain type must
 * stay free to change without breaking the contract.
 */
final class QuizJson {

    /** Same shape as JavaScript's {@code Date.toISOString()}, which the web client and the seed files use. */
    static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private QuizJson() {}

    record QuestionBody(String text, List<String> choices, int correctIndex, int timeLimitSec) {
        static QuestionBody of(Question q) {
            return new QuestionBody(q.text(), q.choices(), q.correctIndex(), q.timeLimitSec());
        }
    }

    record QuizBody(String id, String title, List<QuestionBody> questions, String createdAt) {
        static QuizBody of(Quiz quiz) {
            return new QuizBody(
                    quiz.id(),
                    quiz.title(),
                    quiz.questions().stream().map(QuestionBody::of).toList(),
                    format(quiz.createdAt()));
        }
    }

    record QuizSummary(String id, String title, int questionCount, String createdAt) {
        static QuizSummary of(Quiz quiz) {
            return new QuizSummary(quiz.id(), quiz.title(), quiz.questions().size(), format(quiz.createdAt()));
        }
    }

    /** Input after schema validation; extra keys are ignored like in zod. */
    record QuizInput(String title, List<QuestionBody> questions) {}

    /**
     * One problem with the input, shaped like a zod issue so the editor can reuse its translations.
     *
     * @param code zod-style code ({@code too_small}, {@code too_big}, {@code invalid_type}, {@code custom}, ...)
     * @param path property names and array indices from the root
     */
    record Issue(String code, List<Object> path, String message) {}

    record ErrorBody(String error, List<Issue> issues) {}

    static String format(Instant instant) {
        return TIMESTAMP.format(instant);
    }
}
