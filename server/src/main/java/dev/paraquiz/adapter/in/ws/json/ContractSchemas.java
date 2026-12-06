package dev.paraquiz.adapter.in.ws.json;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import tools.jackson.databind.JsonNode;

/**
 * The JSON Schemas exported from {@code packages/shared} (ADR-0014), loaded from {@code classpath:contract/}.
 *
 * <p>Why JSON Schema at runtime instead of only mapping to records: the zod schemas are the single source of truth for
 * both sides, so the server must enforce exactly the same rules (PIN pattern, token length, choice range) as the
 * client, and drift is caught by {@code contract:check} instead of by a hand-written Java copy of the rules.
 *
 * <p>Schemas are compiled once on first use and cached; {@link Schema} is thread-safe for validation.
 */
public final class ContractSchemas {

    /** Classpath root the build copies {@code contract/schemas} into. */
    public static final String ROOT = "contract/";

    /** Absolute base for the relative {@code $id}s; never fetched, every schema is read from the classpath. */
    private static final String BASE_IRI = "https://contract.paraquiz.invalid/";

    public static final String CLIENT_MESSAGE = "messages/client-message.json";
    public static final String SERVER_MESSAGE = "messages/server-message.json";
    public static final String HOST_VIEW = "views/host-view.json";
    public static final String PLAYER_VIEW = "views/player-view.json";

    private final SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private final ClassLoader classLoader;
    private final Map<String, Schema> cache = new ConcurrentHashMap<>();

    public ContractSchemas() {
        this(ContractSchemas.class.getClassLoader());
    }

    public ContractSchemas(ClassLoader classLoader) {
        this.classLoader = Objects.requireNonNull(classLoader, "classLoader");
    }

    /** {@code "player:answer" -> "commands/player.answer.payload.json"}. */
    public static String payloadSchema(String commandType) {
        return "commands/" + commandType.replace(':', '.') + ".payload.json";
    }

    /** {@code "player:answer" -> "commands/player.answer.ack.json"}. */
    public static String ackSchema(String commandType) {
        return "commands/" + commandType.replace(':', '.') + ".ack.json";
    }

    /** Whether {@code path} (relative to {@link #ROOT}) exists on the classpath. */
    public boolean exists(String path) {
        return cache.containsKey(path) || classLoader.getResource(ROOT + path) != null;
    }

    /**
     * Validates {@code instance} against the schema at {@code path}.
     *
     * @return the violations, empty if valid
     * @throws IllegalArgumentException if there is no such schema (a programming error, not bad input)
     */
    public List<Violation> validate(String path, JsonNode instance) {
        return schema(path).validate(instance).stream().map(Violation::of).toList();
    }

    private Schema schema(String path) {
        return cache.computeIfAbsent(path, this::load);
    }

    private Schema load(String path) {
        try (InputStream in = classLoader.getResourceAsStream(ROOT + path)) {
            if (in == null) {
                throw new IllegalArgumentException("no contract schema " + ROOT + path);
            }
            // the exported $ids are relative ("messages/client-message.json"); they need an absolute base to resolve
            Schema schema = registry.getSchema(SchemaLocation.of(BASE_IRI + path), in, InputFormat.JSON);
            schema.initializeValidators();
            return schema;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * One schema violation.
     *
     * @param path JSON path of the offending value, e.g. {@code $.payload.pin}
     * @param keyword the failing JSON Schema keyword ({@code pattern}, {@code required}, ...)
     * @param message human readable description
     */
    public record Violation(String path, String keyword, String message) {
        static Violation of(Error error) {
            return new Violation(String.valueOf(error.getInstanceLocation()), error.getKeyword(), error.getMessage());
        }
    }
}
