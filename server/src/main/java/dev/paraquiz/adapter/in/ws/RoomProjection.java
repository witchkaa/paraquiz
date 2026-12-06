package dev.paraquiz.adapter.in.ws;

import dev.paraquiz.domain.game.GameRoom;
import dev.paraquiz.domain.game.GameRoomSnapshot;
import dev.paraquiz.domain.view.HostView;
import dev.paraquiz.domain.view.PlayerView;
import java.time.InstantSource;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * One room state, shared by all local connections of the room, that turns into personalised views on demand.
 *
 * <p>Why lazy and shared: a {@code RoomChanged} reaches every instance, but only instances with connections of that
 * room need views, and they need the room restored once per event, not once per connection. Views are built on the
 * connection's outbox thread (off the publisher's thread), so a slow projection never holds the room lock.
 * Synchronized because {@link GameRoom} is not thread-safe and several outboxes project from the same instance.
 */
final class RoomProjection {

    private static final Supplier<String> NO_IDS = () -> {
        throw new IllegalStateException("a projection never creates players");
    };

    private final GameRoomSnapshot snapshot;
    private final InstantSource clock;
    private GameRoom room;

    RoomProjection(GameRoomSnapshot snapshot, InstantSource clock) {
        this.snapshot = Objects.requireNonNull(snapshot, "snapshot");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    String pin() {
        return snapshot.pin();
    }

    long version() {
        return snapshot.version();
    }

    synchronized HostView hostView() {
        return room().hostView();
    }

    /** Empty for a player who is no longer in the room (kicked). */
    synchronized Optional<PlayerView> playerView(String playerId) {
        GameRoom restored = room();
        return restored.hasPlayer(playerId) ? Optional.of(restored.playerView(playerId)) : Optional.empty();
    }

    private GameRoom room() {
        if (room == null) {
            room = GameRoom.restore(snapshot, clock, NO_IDS);
        }
        return room;
    }
}
