package dev.paraquiz.application.port.out;

import java.util.Objects;

/** Who a session token belongs to. */
public record PlayerSession(String pin, String playerId) {
    public PlayerSession {
        Objects.requireNonNull(pin, "pin");
        Objects.requireNonNull(playerId, "playerId");
    }
}
