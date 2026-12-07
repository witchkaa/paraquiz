package dev.paraquiz.adapter.in.ws;

import dev.paraquiz.application.port.out.RemovalReason;
import dev.paraquiz.application.port.out.RoomEvent;
import java.time.InstantSource;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Turns {@link RoomEvent}s into frames for the LOCAL connections of the room (ADR-0011: every instance receives every
 * event and serves only its own sockets).
 *
 * <p>Runs on the publisher's thread (in memory: inside the room lock), so it only looks connections up and queues
 * work; restoring the room, projecting views and writing happen on each connection's outbox.
 */
final class RoomFanout implements Consumer<RoomEvent> {

    private final ConnectionRegistry registry;
    private final InstantSource clock;

    RoomFanout(ConnectionRegistry registry, InstantSource clock) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void accept(RoomEvent event) {
        switch (event) {
            case RoomEvent.RoomChanged changed -> {
                var connections = registry.inRoom(changed.pin());
                if (connections.isEmpty()) {
                    return;
                }
                RoomProjection projection = new RoomProjection(changed.snapshot(), clock);
                connections.forEach(c -> c.offerState(projection));
            }
            case RoomEvent.PlayerRemoved removed -> {
                Binding.Player player = new Binding.Player(removed.pin(), removed.playerId());
                for (Connection c : registry.inRoom(removed.pin())) {
                    if (c.binding().filter(player::equals).isPresent()) {
                        detach(c, removed.pin(), removed.reason());
                    }
                }
            }
            case RoomEvent.RoomClosed closed -> {
                for (Connection c : registry.inRoom(closed.pin())) {
                    detach(c, closed.pin(), RemovalReason.ROOM_CLOSED);
                }
            }
        }
    }

    /**
     * Unbinds first, synchronously, so the RoomChanged that follows a kick no longer reaches this connection. The
     * compare-and-set makes the announcement happen once even if the connection noticed the removal itself (R9).
     */
    private void detach(Connection connection, String pin, RemovalReason reason) {
        Optional<Binding> bound = connection.binding().filter(b -> b.pin().equals(pin));
        registry.leaveRoom(pin, connection);
        if (bound.isPresent() && connection.unbindIf(bound.get()) && bound.get() instanceof Binding.Player) {
            connection.send(Outbound.removed(reason));
        }
    }
}
