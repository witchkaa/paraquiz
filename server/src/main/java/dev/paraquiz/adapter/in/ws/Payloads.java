package dev.paraquiz.adapter.in.ws;

import dev.paraquiz.domain.Phase;
import java.util.Locale;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Command payloads as records. Mapped only AFTER the JSON has passed {@code commands/<type>.payload.json}, so the
 * records need no validation of their own (ADR-0014).
 */
final class Payloads {

    private Payloads() {}

    /**
     * Maps a validated payload to its record; empty if that still fails. The schema should make this impossible, but a
     * gap between schema and record (review R12: an index beyond {@code int}) must end in {@code INVALID_PAYLOAD}, not
     * in an ERROR stack trace per frame.
     */
    static <T> Optional<T> read(JsonMapper mapper, JsonNode payload, Class<T> type) {
        try {
            return Optional.ofNullable(mapper.treeToValue(payload, type));
        } catch (JacksonException | IllegalArgumentException unreadable) {
            return Optional.empty();
        }
    }

    /** {@code question | reveal | leaderboard} -> the domain phase; empty for anything else. */
    static Optional<Phase> phase(String wire) {
        try {
            return Optional.of(Phase.valueOf(wire.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException | NullPointerException unknown) {
            return Optional.empty();
        }
    }

    /** {@code hostKey} is optional on the wire (null when absent); required only when the server has HOST_KEY. */
    record HostCreate(String quizId, String hostKey) {}

    record HostAuth(String pin, String hostToken) {}

    /** {@code expectedPhase} is one of {@code question | reveal | leaderboard} (the schema's enum). */
    record HostNext(String pin, String hostToken, String expectedPhase, int expectedQuestionIndex) {}

    record HostKick(String pin, String hostToken, String playerId) {}

    record PlayerJoin(String pin, String nickname) {}

    record PlayerRejoin(String pin, String sessionToken) {}

    record PlayerAnswer(String pin, int questionIndex, int choiceIndex) {}
}
