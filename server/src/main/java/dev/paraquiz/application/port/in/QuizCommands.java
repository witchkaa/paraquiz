package dev.paraquiz.application.port.in;

import dev.paraquiz.domain.Result;
import dev.paraquiz.domain.Unit;
import dev.paraquiz.domain.quiz.Quiz;
import java.util.Optional;

/** Write side of the quiz REST API (FR-2, FR-3). */
public interface QuizCommands {

    /**
     * Whether a client may create a quiz at all, checked before the body is even read: {@code RATE_LIMITED} when
     * {@code clientKey} (the IP) created too many (review R4), {@code NOT_AUTHORIZED} without the host key when one is
     * set (ADR-0017). The adapter calls it before {@link #createQuiz}.
     */
    Result<Unit> admitCreation(Optional<String> hostKey, String clientKey);

    /** Stores a new quiz; {@code INVALID_PAYLOAD} if it breaks a domain rule. */
    Result<Quiz> createQuiz(QuizDraft draft);
}
