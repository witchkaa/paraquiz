package dev.paraquiz.adapter.in.ws.json;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.paraquiz.domain.Phase;
import java.util.Locale;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

/**
 * The one JSON mapping of the server (WebSocket frames, REST bodies, quiz files), so that what the contract tests
 * validate is exactly what goes on the wire (ADR-0014).
 *
 * <p>Why these settings and not Jackson's defaults:
 * <ul>
 *   <li>{@link Phase} is written in lower case ({@code "lobby"}): the contract's {@code PhaseSchema} is lower case,
 *       but the domain must not carry Jackson annotations (ADR-0015), so the translation lives here.
 *   <li>Nulls are ALWAYS written: zod's {@code .nullable()} makes the key required, so an omitted {@code reveal} would
 *       fail validation on the client. Pinned explicitly instead of relying on the default inclusion.
 *   <li>Unknown properties are ignored on input: the payload schemas allow extra keys, and they are validated against
 *       the JSON Schema before any mapping, so a stray key must not turn into an exception.
 * </ul>
 * Other enums ({@code ErrorCode}, {@code QuestionFlag}, {@code RemovalReason}) are written by name, Jackson's default,
 * which matches the contract's upper-case enums.
 */
public final class WireJson {

    private WireJson() {}

    /** A new, fully configured mapper. Immutable and thread-safe; create once and share. */
    public static JsonMapper mapper() {
        return JsonMapper.builder()
                .addModule(module())
                .changeDefaultPropertyInclusion(incl -> incl.withValueInclusion(JsonInclude.Include.ALWAYS)
                        .withContentInclusion(JsonInclude.Include.ALWAYS))
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
    }

    /** The wire-format serializers for domain types that must not know about JSON. */
    public static SimpleModule module() {
        SimpleModule module = new SimpleModule("paraquiz-wire");
        module.addSerializer(Phase.class, new PhaseSerializer());
        return module;
    }

    /** {@code Phase.LOBBY -> "lobby"}. */
    static final class PhaseSerializer extends ValueSerializer<Phase> {
        @Override
        public void serialize(Phase value, JsonGenerator gen, SerializationContext ctxt) {
            gen.writeString(value.name().toLowerCase(Locale.ROOT));
        }
    }
}
