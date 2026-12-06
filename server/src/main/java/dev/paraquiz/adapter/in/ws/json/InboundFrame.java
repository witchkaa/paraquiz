package dev.paraquiz.adapter.in.ws.json;

import java.util.Objects;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/**
 * A client frame after parsing and contract validation. Sealed so the dispatcher handles every outcome, including
 * rejection, as a value: a bad frame must never become an exception that closes the socket (CLAUDE.md hard rule).
 */
public sealed interface InboundFrame {

    /** A valid command; {@code payload} has passed {@code commands/<type>.payload.json}. */
    record Command(String type, long id, JsonNode payload) implements InboundFrame {
        public Command {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(payload, "payload");
        }
    }

    /** A valid {@code sys:pong} echoing the server's ping time {@code t} (epoch ms). */
    record Pong(long t) implements InboundFrame {}

    /**
     * An invalid frame.
     *
     * @param id the command id if one could be extracted, so the client's pending request can be failed with an ack
     * @param reason short, client-safe description of the first violation
     */
    record Rejected(Optional<Long> id, String reason) implements InboundFrame {
        public Rejected {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(reason, "reason");
        }
    }
}
