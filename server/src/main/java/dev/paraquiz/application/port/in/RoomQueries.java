package dev.paraquiz.application.port.in;

import dev.paraquiz.domain.game.GameRoomSnapshot;
import java.util.Optional;

/**
 * Read side of a running room, for the transport.
 *
 * <p>Why it exists: {@code RoomChanged} is published while a command runs, i.e. before the WebSocket adapter knows
 * which connection the new host or player belongs to. A connection that just bound (create, join, rejoin, and above
 * all {@code host:resume} after a failover, which changes nothing and publishes nothing) needs the current state once
 * to start from; afterwards it follows the events.
 */
public interface RoomQueries {

    /** The current state of the room, empty if there is no such room. */
    Optional<GameRoomSnapshot> findRoom(String pin);
}
