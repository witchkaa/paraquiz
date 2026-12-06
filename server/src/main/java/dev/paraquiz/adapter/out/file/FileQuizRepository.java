package dev.paraquiz.adapter.out.file;

import dev.paraquiz.application.port.out.QuizRepository;
import dev.paraquiz.domain.quiz.Question;
import dev.paraquiz.domain.quiz.Quiz;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Quizzes as one JSON file per quiz ({@code <id>.json}, the contract's {@code rest/quiz.json} shape) in a directory
 * (FR-3, ADR-0006).
 *
 * <p>Why no cache: with the Redis profile several instances share the directory through a volume; a quiz created on
 * one instance must be startable on another right away. Quizzes are few and small, so reading the files is cheap.
 *
 * <p>Writes go to a temporary file in the same directory and are then moved over the target atomically, so a reader
 * (or a crash) never sees half a file. Ids that are not safe file names are treated as unknown, which also closes
 * path traversal through {@code GET /api/quizzes/{id}} and {@code host:create}.
 */
public final class FileQuizRepository implements QuizRepository {

    private static final System.Logger LOG = System.getLogger(FileQuizRepository.class.getName());
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9_-]{1,100}");
    private static final String SUFFIX = ".json";
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private final Path directory;
    private final JsonMapper mapper;

    /**
     * @param seeds quiz files (JSON text) written into {@code directory} when it contains no quiz yet, so a fresh
     *     installation has something to play
     */
    public FileQuizRepository(Path directory, JsonMapper mapper, List<String> seeds) {
        this.directory = Objects.requireNonNull(directory, "directory").toAbsolutePath();
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        try {
            Files.createDirectories(this.directory);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot create quiz directory " + this.directory, e);
        }
        if (quizFiles().isEmpty()) {
            seeds.forEach(json -> parse(json).ifPresent(this::save));
        }
    }

    @Override
    public List<Quiz> findAll() {
        List<Quiz> quizzes = new ArrayList<>();
        for (Path file : quizFiles()) {
            read(file).ifPresent(quizzes::add);
        }
        quizzes.sort(Comparator.comparing(Quiz::createdAt).thenComparing(Quiz::id));
        return List.copyOf(quizzes);
    }

    @Override
    public Optional<Quiz> findById(String id) {
        if (id == null || !SAFE_ID.matcher(id).matches()) {
            return Optional.empty();
        }
        return read(fileOf(id)).filter(quiz -> quiz.id().equals(id));
    }

    @Override
    public Quiz save(Quiz quiz) {
        if (!SAFE_ID.matcher(quiz.id()).matches()) {
            throw new IllegalArgumentException("quiz id is not a safe file name: " + quiz.id());
        }
        Path target = fileOf(quiz.id());
        Path tmp = null;
        try {
            tmp = Files.createTempFile(directory, ".quiz-", ".tmp");
            Files.writeString(tmp, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(QuizFile.of(quiz)));
            makeReadable(tmp);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException notSupported) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return quiz;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + target, e);
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                    // the temporary file was moved or never written; nothing to clean up
                }
            }
        }
    }

    /** Temporary files are created owner-only (0600); a quiz file is not a secret and may be read by other users. */
    private static void makeReadable(Path file) throws IOException {
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        } catch (UnsupportedOperationException notPosix) {
            // e.g. Windows: the default ACL already lets the user read the file
        }
    }

    private Path fileOf(String id) {
        return directory.resolve(id + SUFFIX);
    }

    private List<Path> quizFiles() {
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory, "*" + SUFFIX)) {
            stream.forEach(files::add);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot list " + directory, e);
        }
        return files;
    }

    private Optional<Quiz> read(Path file) {
        String json;
        try {
            json = Files.readString(file);
        } catch (NoSuchFileException missing) {
            return Optional.empty();
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "cannot read " + file, e);
            return Optional.empty();
        }
        Optional<Quiz> quiz = parse(json);
        if (quiz.isEmpty()) {
            LOG.log(System.Logger.Level.WARNING, "skipping invalid quiz file " + file);
        }
        return quiz;
    }

    /** A broken file must not break the quiz list: it is skipped (and logged by the caller). */
    private Optional<Quiz> parse(String json) {
        try {
            return Optional.of(mapper.readValue(json, QuizFile.class).toQuiz());
        } catch (JacksonException | IllegalArgumentException | NullPointerException
                | java.time.format.DateTimeParseException invalid) {
            return Optional.empty();
        }
    }

    /** The on-disk format: the contract's {@code Quiz}. */
    record QuizFile(String id, String title, List<QuestionFile> questions, String createdAt) {
        static QuizFile of(Quiz quiz) {
            return new QuizFile(
                    quiz.id(),
                    quiz.title(),
                    quiz.questions().stream().map(QuestionFile::of).toList(),
                    TIMESTAMP.format(quiz.createdAt()));
        }

        Quiz toQuiz() {
            if (id == null || !SAFE_ID.matcher(id).matches()) {
                throw new IllegalArgumentException("invalid id");
            }
            return new Quiz(id, title, questions.stream().map(QuestionFile::toQuestion).toList(), Instant.parse(createdAt));
        }
    }

    record QuestionFile(String text, List<String> choices, int correctIndex, int timeLimitSec) {
        static QuestionFile of(Question q) {
            return new QuestionFile(q.text(), q.choices(), q.correctIndex(), q.timeLimitSec());
        }

        Question toQuestion() {
            return new Question(text, choices, correctIndex, timeLimitSec);
        }
    }
}
