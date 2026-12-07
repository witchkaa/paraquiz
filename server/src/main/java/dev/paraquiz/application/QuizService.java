package dev.paraquiz.application;

import dev.paraquiz.application.port.in.QuizCommands;
import dev.paraquiz.application.port.in.QuizDraft;
import dev.paraquiz.application.port.in.QuizQueries;
import dev.paraquiz.application.port.out.JoinRateLimiter;
import dev.paraquiz.application.port.out.QuizRepository;
import dev.paraquiz.domain.ErrorCode;
import dev.paraquiz.domain.Result;
import dev.paraquiz.domain.Unit;
import dev.paraquiz.domain.quiz.Quiz;
import java.time.InstantSource;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/** Quiz list and editor use cases (FR-1..FR-3). */
public final class QuizService implements QuizQueries, QuizCommands {

    private final QuizRepository repository;
    private final InstantSource clock;
    private final Supplier<String> idGenerator;

    /** Quiz creation shares the per-client limiter of joins under its own key (review R4). */
    static final String QUIZ_CREATION_PREFIX = "create-quiz:";

    private final HostKey hostKey;
    private final JoinRateLimiter limiter;

    /** Without a host key and without a creation limit (tests, tools). */
    public QuizService(QuizRepository repository, InstantSource clock, Supplier<String> idGenerator) {
        this(repository, clock, idGenerator, HostKey.disabled(), clientKey -> true);
    }

    /**
     * @param hostKey required by {@link #admitCreation} when enabled (ADR-0017)
     * @param limiter counts creations per client key (review R4)
     */
    public QuizService(
            QuizRepository repository,
            InstantSource clock,
            Supplier<String> idGenerator,
            HostKey hostKey,
            JoinRateLimiter limiter) {
        this.hostKey = Objects.requireNonNull(hostKey, "hostKey");
        this.limiter = Objects.requireNonNull(limiter, "limiter");
        this.repository = Objects.requireNonNull(repository, "repository");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
    }

    @Override
    public List<Quiz> listQuizzes() {
        return repository.findAll();
    }

    @Override
    public Result<Unit> admitCreation(Optional<String> presentedHostKey, String clientKey) {
        if (!limiter.tryAcquire(QUIZ_CREATION_PREFIX + clientKey)) {
            return Result.err(ErrorCode.RATE_LIMITED);
        }
        return hostKey.admits(presentedHostKey) ? Result.ok() : Result.err(ErrorCode.NOT_AUTHORIZED);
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
