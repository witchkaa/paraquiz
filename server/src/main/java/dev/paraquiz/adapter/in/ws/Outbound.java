package dev.paraquiz.adapter.in.ws;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.paraquiz.application.port.out.RemovalReason;
import dev.paraquiz.domain.ErrorCode;
import dev.paraquiz.domain.view.HostView;
import dev.paraquiz.domain.view.PlayerView;

/**
 * Server -> client frames, field for field as {@code messages/server-message.json} and {@code commands/*.ack.json}.
 * Records with a constant {@code type} instead of polymorphic Jackson typing: the wire format stays obvious and the
 * contract tests check it.
 */
final class Outbound {

    private Outbound() {}

    record Ack(String type, long id, Object result) {
        Ack(long id, Object result) {
            this("ack", id, result);
        }
    }

    record Push(String type, Object payload) {}

    static Push hostState(HostView view) {
        return new Push("host:state", view);
    }

    static Push playerState(PlayerView view) {
        return new Push("player:state", view);
    }

    static Push removed(RemovalReason reason) {
        return new Push("player:removed", new Removed(reason));
    }

    static Push ping(long t) {
        return new Push("sys:ping", new Ping(t));
    }

    record Removed(RemovalReason reason) {}

    record Ping(long t) {}

    /** {@code { ok: true }}. */
    record Ok(boolean ok) {
        static final Ok INSTANCE = new Ok(true);
    }

    /** host:create. */
    record PinOk(boolean ok, String pin, String hostToken) {
        PinOk(String pin, String hostToken) {
            this(true, pin, hostToken);
        }
    }

    /** player:join. */
    record JoinOk(boolean ok, String playerId, String sessionToken) {
        JoinOk(String playerId, String sessionToken) {
            this(true, playerId, sessionToken);
        }
    }

    /** player:rejoin. */
    record RejoinOk(boolean ok, String playerId) {
        RejoinOk(String playerId) {
            this(true, playerId);
        }
    }

    /** {@code AckError}; {@code message} is optional (not nullable) in the contract, so it is omitted when absent. */
    record Error(boolean ok, ErrorCode error, @JsonInclude(JsonInclude.Include.NON_NULL) String message) {
        Error(ErrorCode error, String message) {
            this(false, error, message);
        }

        Error(ErrorCode error) {
            this(false, error, null);
        }
    }
}
