package dev.paraquiz.application;

import dev.paraquiz.application.port.in.QuizCommands;
import dev.paraquiz.application.port.in.QuizDraft;
import dev.paraquiz.application.port.in.QuizQueries;
import dev.paraquiz.application.port.out.QuizRepository;
import dev.paraquiz.domain.ErrorCode;
import dev.paraquiz.domain.Result;
import dev.paraquiz.domain.quiz.Quiz;
import java.time.InstantSource;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** Quiz list and editor use cases (FR-1..FR-3). */
public final class QuizService implements QuizQueries, QuizCommands {

    private final QuizRepository repository;
    private final InstantSource clock;
    private final Supplier<String> idGenerator;

    public QuizService(QuizRepository repository, InstantSource clock, Supplier<String> idGenerator) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
    }

    @Override
    public List<Quiz> listQuizzes() {
        return repository.findAll();
    }

    @Override
    public Result<Quiz> getQuiz(String id) {
        return repository.findById(id).map(Result::ok).orElseGet(() -> Result.err(ErrorCode.QUIZ_NOT_FOUND));
    }

    @Override
    public Result<Quiz> createQuiz(QuizDraft draft) {
        if (draft.title() == null || draft.title().isBlank()) {
            return Result.err(ErrorCode.INVALID_PAYLOAD);
        }
        Quiz quiz;
        try {
            quiz = new Quiz(idGenerator.get(), draft.title().strip(), draft.questions(), clock.instant());
        } catch (IllegalArgumentException invalid) {
            return Result.err(ErrorCode.INVALID_PAYLOAD);
        }
        return Result.ok(repository.save(quiz));
    }
}
