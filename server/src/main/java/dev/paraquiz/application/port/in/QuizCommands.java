package dev.paraquiz.application.port.in;

import dev.paraquiz.domain.Result;
import dev.paraquiz.domain.quiz.Quiz;

/** Write side of the quiz REST API (FR-2, FR-3). */
public interface QuizCommands {

    /** Stores a new quiz; {@code INVALID_PAYLOAD} if it breaks a domain rule. */
    Result<Quiz> createQuiz(QuizDraft draft);
}
