package dev.paraquiz.application.port.in;

import dev.paraquiz.domain.Result;
import dev.paraquiz.domain.quiz.Quiz;
import java.util.List;

/** Read side of the quiz REST API (FR-1). */
public interface QuizQueries {

    List<Quiz> listQuizzes();

    /** {@code QUIZ_NOT_FOUND} if there is no such quiz. */
    Result<Quiz> getQuiz(String id);
}
