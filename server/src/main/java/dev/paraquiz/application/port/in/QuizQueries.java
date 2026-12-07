package dev.paraquiz.application.port.in;

import dev.paraquiz.domain.quiz.Quiz;
import java.util.List;

/**
 * Read side of the quiz REST API (FR-1). There is deliberately no "get one quiz": a quiz includes its answer key, and
 * the endpoint that returned it let any student read the key with DevTools (review R1). The host never needs it; the
 * key reaches the host only in the reveal phase of a running game.
 */
public interface QuizQueries {

    List<Quiz> listQuizzes();
}
