package dev.paraquiz.adapter.in.rest;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import com.networknt.schema.path.NodePath;
import dev.paraquiz.adapter.in.rest.QuizJson.Issue;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Validates a quiz body against {@code classpath:contract/rest/quiz-input.json} (ADR-0014) and reports zod-like issues.
 *
 * <p>Why a copy of the loading code in the WebSocket adapter: adapters must not depend on each other (ADR-0015), and
 * the shared part is a dozen lines of library calls.
 */
final class QuizInputValidator {

    private static final String PATH = "rest/quiz-input.json";

    private final Schema schema;

    QuizInputValidator() {
        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        try (InputStream in = QuizInputValidator.class.getClassLoader().getResourceAsStream("contract/" + PATH)) {
            if (in == null) {
                throw new IllegalStateException("contract/" + PATH + " is not on the classpath");
            }
            // the exported $id is relative; give it an absolute base that is never fetched
            schema = registry.getSchema(SchemaLocation.of("https://contract.paraquiz.invalid/" + PATH), in, InputFormat.JSON);
            schema.initializeValidators();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    List<Issue> validate(JsonNode body) {
        return schema.validate(body).stream().map(QuizInputValidator::issue).toList();
    }

    private static Issue issue(Error error) {
        List<Object> path = path(error.getInstanceLocation());
        String keyword = String.valueOf(error.getKeyword());
        if ("required".equals(keyword) && error.getProperty() != null) {
            path.add(error.getProperty());
        }
        return new Issue(code(keyword), List.copyOf(path), error.getMessage());
    }

    private static List<Object> path(NodePath location) {
        List<Object> path = new ArrayList<>();
        if (location != null) {
            for (int i = 0; i < location.getNameCount(); i++) {
                path.add(location.getElement(i));
            }
        }
        return path;
    }

    /** networknt keyword -> zod issue code, the vocabulary the web editor translates. */
    private static String code(String keyword) {
        return switch (keyword) {
            case "minLength", "minItems", "minimum", "exclusiveMinimum" -> "too_small";
            case "maxLength", "maxItems", "maximum", "exclusiveMaximum" -> "too_big";
            case "type", "required" -> "invalid_type";
            case "pattern", "format" -> "invalid_format";
            default -> "custom";
        };
    }
}
