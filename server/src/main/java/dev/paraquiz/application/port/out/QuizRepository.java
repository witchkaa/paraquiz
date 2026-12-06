package dev.paraquiz.application.port.out;

import dev.paraquiz.domain.quiz.Quiz;
import java.util.List;
import java.util.Optional;

/** Persistent quizzes (FR-3). */
public interface QuizRepository {

    List<Quiz> findAll();

    Optional<Quiz> findById(String id);

    /** Stores the quiz (insert or replace by id) and returns what was stored. */
    Quiz save(Quiz quiz);
}
