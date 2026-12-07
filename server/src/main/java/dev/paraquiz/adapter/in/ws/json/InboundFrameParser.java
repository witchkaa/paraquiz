package dev.paraquiz.adapter.in.ws.json;

import dev.paraquiz.adapter.in.ws.json.ContractSchemas.Violation;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Text frame -> {@link InboundFrame}, validating against the contract BEFORE anything is mapped to a record
 * (ADR-0014, server rules).
 *
 * <p>Two steps: the envelope against {@code messages/client-message.json} (which knows every command type and the id
 * rules), then the payload against the command's own {@code commands/<type>.payload.json}. The second step is
 * redundant for a correct contract but gives a precise error path and guards against the envelope schema and the
 * per-command schemas drifting apart.
 */
public final class InboundFrameParser {

    /** Every command a client may send; mirrors {@code COMMANDS} in {@code packages/shared/src/protocol.ts}. */
    public static final Set<String> COMMANDS = Set.of(
            "host:create",
            "host:resume",
            "host:start",
            "host:next",
            "host:kick",
            "player:join",
            "player:rejoin",
            "player:answer");

    public static final String PONG = "sys:pong";

    static final String MISSING_ID = "id must be a non-negative integer";

    private static final int MAX_REASON_LENGTH = 200;

    private final JsonMapper mapper;
    private final ContractSchemas schemas;

    public InboundFrameParser(JsonMapper mapper, ContractSchemas schemas) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.schemas = Objects.requireNonNull(schemas, "schemas");
    }

    /** Never throws for any input. */
    public InboundFrame parse(String text) {
        try {
            return parseUnchecked(text);
        } catch (RuntimeException unexpected) {
            // a validator or number-conversion corner case; the client gets INVALID_PAYLOAD, the log no stack trace (R12)
            System.getLogger(InboundFrameParser.class.getName())
                    .log(System.Logger.Level.DEBUG, "unparseable frame: " + unexpected);
            return new InboundFrame.Rejected(Optional.empty(), "unreadable frame");
        }
    }

    private InboundFrame parseUnchecked(String text) {
        JsonNode root;
        try {
            root = mapper.readTree(text);
        } catch (JacksonException malformed) {
            return new InboundFrame.Rejected(Optional.empty(), "malformed JSON");
        }
        if (root == null || !root.isObject()) {
            return new InboundFrame.Rejected(Optional.empty(), "frame must be a JSON object");
        }
        Optional<Long> id = extractId(root);
        String type = root.path("type").isString() ? root.get("type").stringValue() : "";
        if (!COMMANDS.contains(type) && !PONG.equals(type)) {
            return new InboundFrame.Rejected(id, "unknown type");
        }
        List<Violation> envelope = schemas.validate(ContractSchemas.CLIENT_MESSAGE, root);
        JsonNode payload = root.path("payload");
        if (PONG.equals(type)) {
            JsonNode t = payload.path("t");
            if (!envelope.isEmpty()) {
                return new InboundFrame.Rejected(id, describe(envelope));
            }
            return t.isIntegralNumber() && t.canConvertToLong()
                    ? new InboundFrame.Pong(t.longValue())
                    : new InboundFrame.Rejected(id, "$.payload.t: must be an integer");
        }
        // the envelope's oneOf reports a failure for every branch; the command's own schema names the real problem
        List<Violation> payloadViolations = payload.isObject()
                ? schemas.validate(ContractSchemas.payloadSchema(type), payload)
                : List.of(new Violation("$.payload", "type", "payload must be an object"));
        if (!payloadViolations.isEmpty()) {
            return new InboundFrame.Rejected(id, describe(payloadViolations));
        }
        if (id.isEmpty()) {
            return new InboundFrame.Rejected(id, MISSING_ID);
        }
        if (!envelope.isEmpty()) {
            return new InboundFrame.Rejected(id, describe(envelope));
        }
        return new InboundFrame.Command(type, id.get(), payload);
    }

    /** The id of a frame that will not be validated (rate limited), if it has one. Never throws. */
    public Optional<Long> idOf(String text) {
        try {
            JsonNode root = mapper.readTree(text);
            return root != null && root.isObject() ? extractId(root) : Optional.empty();
        } catch (JacksonException malformed) {
            return Optional.empty();
        }
    }

    /** The command id if it is a non-negative integer that fits a long, as the contract requires. */
    static Optional<Long> extractId(JsonNode root) {
        JsonNode id = root.path("id");
        if (id.isIntegralNumber() && id.canConvertToLong() && id.longValue() >= 0) {
            return Optional.of(id.longValue());
        }
        return Optional.empty();
    }

    private static String describe(List<Violation> violations) {
        Violation first = violations.getFirst();
        String reason = first.path() + ": " + first.message();
        return reason.length() > MAX_REASON_LENGTH ? reason.substring(0, MAX_REASON_LENGTH) : reason;
    }
}
