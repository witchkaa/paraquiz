package dev.paraquiz.adapter.in.rest;

import dev.paraquiz.adapter.in.rest.QuizJson.ErrorBody;
import dev.paraquiz.adapter.in.rest.QuizJson.Issue;
import dev.paraquiz.adapter.in.rest.QuizJson.QuestionBody;
import dev.paraquiz.adapter.in.rest.QuizJson.QuizBody;
import dev.paraquiz.adapter.in.rest.QuizJson.QuizInput;
import dev.paraquiz.adapter.in.rest.QuizJson.QuizSummary;
import dev.paraquiz.application.port.in.QuizCommands;
import dev.paraquiz.application.port.in.QuizDraft;
import dev.paraquiz.application.port.in.QuizQueries;
import dev.paraquiz.domain.ErrorCode;
import dev.paraquiz.domain.Result;
import dev.paraquiz.domain.Unit;
import dev.paraquiz.domain.quiz.Question;
import dev.paraquiz.domain.quiz.Quiz;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The quiz REST API (FR-1..FR-3). Bodies are validated against the JSON Schema contract BEFORE they are mapped
 * (ADR-0014); the rules JSON Schema cannot express ({@code correctIndex < choices.length}, trimmed strings not blank)
 * are enforced by the domain constructors and reported as issues with the same paths zod would use.
 */
@RestController
@RequestMapping("/api/quizzes")
public class QuizController {

    /** A quiz of 50 questions with maximum-length texts is ~25 KB; anything far beyond is not a quiz. */
    static final int MAX_BODY_BYTES = 100 * 1024;

    /** Carries the instance's host key (ADR-0017). */
    static final String HOST_KEY_HEADER = "X-Host-Key";

    private final QuizQueries queries;
    private final QuizCommands commands;
    private final JsonMapper mapper;
    private final QuizInputValidator validator = new QuizInputValidator();

    public QuizController(QuizQueries queries, QuizCommands commands, JsonMapper mapper) {
        this.queries = Objects.requireNonNull(queries, "queries");
        this.commands = Objects.requireNonNull(commands, "commands");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    @GetMapping
    public List<QuizSummary> list() {
        return queries.listQuizzes().stream().map(QuizSummary::of).toList();
    }

    /**
     * Reads the body itself, so an oversized upload is cut off after {@link #MAX_BODY_BYTES} instead of buffered.
     * Without {@code X-Host-Key} matching {@code HOST_KEY} (when set): 401 {@code {"error":"NOT_AUTHORIZED"}}, before
     * the body is read (ADR-0017).
     */
    @PostMapping
    public ResponseEntity<Object> create(
            @RequestHeader(name = HOST_KEY_HEADER, required = false) String hostKey,
            HttpServletRequest request,
            InputStream body)
            throws IOException {
        if (!isJson(request.getContentType())) {
            // a cross-site form or no-cors fetch can only send text/plain and friends (review R4, CSRF)
            return invalid(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    new Issue("invalid_type", List.of(), "Content-Type must be application/json"));
        }
        // the remote address is the client's own; behind a trusted proxy the config's filter has put it there (R10)
        if (commands.admitCreation(Optional.ofNullable(hostKey), request.getRemoteAddr())
                instanceof Result.Err<Unit>(ErrorCode code)) {
            return refused(code);
        }
        byte[] bytes = body.readNBytes(MAX_BODY_BYTES + 1);
        if (bytes.length > MAX_BODY_BYTES) {
            return invalid(HttpStatus.CONTENT_TOO_LARGE, new Issue("too_big", List.of(), "body exceeds 100 KB"));
        }
        JsonNode json;
        try {
            json = mapper.readTree(bytes);
        } catch (JacksonException malformed) {
            return invalid(HttpStatus.BAD_REQUEST, new Issue("invalid_type", List.of(), "body is not valid JSON"));
        }
        if (json == null || json.isMissingNode()) {
            return invalid(HttpStatus.BAD_REQUEST, new Issue("invalid_type", List.of(), "body is empty"));
        }
        List<Issue> issues = validator.validate(json);
        if (!issues.isEmpty()) {
            return ResponseEntity.badRequest().body(new ErrorBody(ErrorCode.INVALID_PAYLOAD.name(), issues));
        }
        QuizInput input = mapper.treeToValue(json, QuizInput.class);
        List<Issue> domainIssues = new ArrayList<>();
        List<Question> questions = toQuestions(input.questions(), domainIssues);
        if (input.title().isBlank()) {
            domainIssues.addFirst(new Issue("too_small", List.of("title"), "title is blank"));
        }
        if (!domainIssues.isEmpty()) {
            return ResponseEntity.badRequest().body(new ErrorBody(ErrorCode.INVALID_PAYLOAD.name(), domainIssues));
        }
        return switch (commands.createQuiz(new QuizDraft(input.title().strip(), questions))) {
            case Result.Ok<Quiz>(Quiz quiz) -> ResponseEntity.status(HttpStatus.CREATED).body(QuizBody.of(quiz));
            case Result.Err<Quiz>(ErrorCode code) -> invalid(HttpStatus.BAD_REQUEST, new Issue("custom", List.of(), code.name()));
        };
    }

    /** Trims like zod's {@code .trim()} and lets the domain check the rest, collecting one issue per problem. */
    private static List<Question> toQuestions(List<QuestionBody> bodies, List<Issue> issues) {
        List<Question> questions = new ArrayList<>();
        for (int i = 0; i < bodies.size(); i++) {
            QuestionBody q = bodies.get(i);
            String text = q.text().strip();
            List<String> choices = q.choices().stream().map(String::strip).toList();
            boolean blank = false;
            if (text.isEmpty()) {
                issues.add(new Issue("too_small", List.of("questions", i, "text"), "text is blank"));
                blank = true;
            }
            for (int c = 0; c < choices.size(); c++) {
                if (choices.get(c).isEmpty()) {
                    issues.add(new Issue("too_small", List.of("questions", i, "choices", c), "choice is blank"));
                    blank = true;
                }
            }
            if (q.correctIndex() >= choices.size()) {
                issues.add(new Issue(
                        "custom",
                        List.of("questions", i, "correctIndex"),
                        "correctIndex must point to an existing choice"));
                continue;
            }
            if (!blank) {
                try {
                    questions.add(new Question(text, choices, q.correctIndex(), q.timeLimitSec()));
                } catch (IllegalArgumentException invalid) {
                    issues.add(new Issue("custom", List.of("questions", i), invalid.getMessage()));
                }
            }
        }
        return questions;
    }

    static boolean isJson(String contentType) {
        if (contentType == null) {
            return false;
        }
        try {
            return MediaType.APPLICATION_JSON.equalsTypeAndSubtype(MediaType.parseMediaType(contentType));
        } catch (InvalidMediaTypeException malformed) {
            return false;
        }
    }

    /** A refusal that is not about the body: {@code {"error": CODE}} with the matching status. */
    private static ResponseEntity<Object> refused(ErrorCode code) {
        HttpStatus status = switch (code) {
            case NOT_AUTHORIZED -> HttpStatus.UNAUTHORIZED;
            case RATE_LIMITED -> HttpStatus.TOO_MANY_REQUESTS;
            default -> HttpStatus.BAD_REQUEST;
        };
        return ResponseEntity.status(status).body(Map.of("error", code.name()));
    }

    private static ResponseEntity<Object> invalid(HttpStatus status, Issue issue) {
        return ResponseEntity.status(status).body(new ErrorBody(ErrorCode.INVALID_PAYLOAD.name(), List.of(issue)));
    }
}
