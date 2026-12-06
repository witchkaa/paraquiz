package dev.paraquiz.adapter.out.memory;

import dev.paraquiz.application.port.out.QuizRepository;
import dev.paraquiz.domain.quiz.Quiz;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Quizzes in memory, oldest first. A stand-in until the JSON-file adapter ({@code adapter.out.file}, T13) exists, and a
 * fast fake for use-case tests. Not durable: FR-3 needs the file adapter.
 */
public final class InMemoryQuizRepository implements QuizRepository {

    private final Map<String, Quiz> quizzes = new ConcurrentHashMap<>();

    public InMemoryQuizRepository() {}

    public InMemoryQuizRepository(Collection<Quiz> initial) {
        initial.forEach(this::save);
    }

    @Override
    public List<Quiz> findAll() {
        return quizzes.values().stream()
                .sorted(Comparator.comparing(Quiz::createdAt).thenComparing(Quiz::id))
                .toList();
    }

    @Override
    public Optional<Quiz> findById(String id) {
        return Optional.ofNullable(quizzes.get(id));
    }

    @Override
    public Quiz save(Quiz quiz) {
        quizzes.put(quiz.id(), quiz);
        return quiz;
    }
}
