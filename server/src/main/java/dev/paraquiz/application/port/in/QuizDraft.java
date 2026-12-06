package dev.paraquiz.application.port.in;

import dev.paraquiz.domain.quiz.Question;
import java.util.List;

/** A quiz from the editor (FR-2) before it has an id and a creation time. */
public record QuizDraft(String title, List<Question> questions) {
    public QuizDraft {
        questions = List.copyOf(questions);
    }
}
