package dev.paraquiz.application.port.out;

import dev.paraquiz.domain.game.GameRoomSnapshot;
import java.util.Objects;

/**
 * Something that happened to a room and that every instance with connections to that room must react to (plan §3).
 * The WebSocket adapter turns {@link RoomChanged} into personalised views for its own connections only.
 */
public sealed interface RoomEvent permits RoomEvent.RoomChanged, RoomEvent.PlayerRemoved, RoomEvent.RoomClosed {

    String pin();

    /** The room's state changed; carries the new snapshot so listeners need not reload it. */
    record RoomChanged(String pin, GameRoomSnapshot snapshot) implements RoomEvent {
        public RoomChanged {
            Objects.requireNonNull(pin, "pin");
            Objects.requireNonNull(snapshot, "snapshot");
        }
    }

    /** A player was removed; their connection should receive {@code player:removed} and be detached. */
    record PlayerRemoved(String pin, String playerId, RemovalReason reason) implements RoomEvent {
        public PlayerRemoved {
            Objects.requireNonNull(pin, "pin");
            Objects.requireNonNull(playerId, "playerId");
            Objects.requireNonNull(reason, "reason");
        }
    }

    /** The room no longer exists. */
    record RoomClosed(String pin) implements RoomEvent {
        public RoomClosed {
            Objects.requireNonNull(pin, "pin");
        }
    }
}
