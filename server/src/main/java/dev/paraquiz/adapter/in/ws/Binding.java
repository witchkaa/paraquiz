package dev.paraquiz.adapter.in.ws;

import java.util.Objects;

/**
 * Who a connection speaks for, set by a successful create/resume (host) or join/rejoin (player). Player commands take
 * the player id from here, never from the payload, so one phone cannot answer for another.
 */
sealed interface Binding {

    String pin();

    record Host(String pin) implements Binding {
        public Host {
            Objects.requireNonNull(pin, "pin");
        }
    }

    record Player(String pin, String playerId) implements Binding {
        public Player {
            Objects.requireNonNull(pin, "pin");
            Objects.requireNonNull(playerId, "playerId");
        }
    }
}
