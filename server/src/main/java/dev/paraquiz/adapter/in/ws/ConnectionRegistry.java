package dev.paraquiz.adapter.in.ws;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The connections of THIS instance, by session id and by bound room. Instances are stateless with respect to games
 * (ADR-0011), but sockets are local: an event about a room is projected only for the sockets found here.
 */
final class ConnectionRegistry {

    private final Map<String, Connection> bySession = new ConcurrentHashMap<>();
    private final Map<String, Set<Connection>> byPin = new ConcurrentHashMap<>();
    /** Session id -> the PIN whose events the connection receives. */
    private final Map<String, String> roomOf = new ConcurrentHashMap<>();

    void add(Connection connection) {
        bySession.put(connection.id(), connection);
    }

    Connection get(String sessionId) {
        return bySession.get(sessionId);
    }

    Collection<Connection> all() {
        return bySession.values();
    }

    /** Forgets the connection completely (socket closed). */
    void remove(Connection connection) {
        bySession.remove(connection.id());
        leaveCurrentRoom(connection);
    }

    /** Makes {@code connection} receive the events of {@code pin} (and no longer those of its previous room). */
    void joinRoom(String pin, Connection connection) {
        String previous = roomOf.put(connection.id(), pin);
        if (previous != null && !previous.equals(pin)) {
            removeMember(previous, connection);
        }
        byPin.compute(pin, (key, set) -> {
            Set<Connection> members = set == null ? ConcurrentHashMap.newKeySet() : set;
            members.add(connection);
            return members;
        });
    }

    void leaveRoom(String pin, Connection connection) {
        roomOf.remove(connection.id(), pin);
        removeMember(pin, connection);
    }

    /**
     * Leaves whatever room the connection receives events of. Tracked here rather than read from the binding, because
     * a connection can unbind itself (review R9) and would otherwise stay a member of its old room forever.
     */
    void leaveCurrentRoom(Connection connection) {
        String pin = roomOf.remove(connection.id());
        if (pin != null) {
            removeMember(pin, connection);
        }
    }

    private void removeMember(String pin, Connection connection) {
        byPin.computeIfPresent(pin, (key, set) -> {
            set.remove(connection);
            return set.isEmpty() ? null : set;
        });
    }

    /** The local connections bound to {@code pin}; a snapshot, safe to iterate while others bind. */
    List<Connection> inRoom(String pin) {
        Set<Connection> members = byPin.get(pin);
        return members == null ? List.of() : List.copyOf(members);
    }

    /** Whether another open local connection is bound to the same player (a reload opened the new one first). */
    boolean hasOtherConnection(Binding.Player player, Connection except) {
        return inRoom(player.pin()).stream()
                .filter(c -> c != except && c.isOpen())
                .anyMatch(c -> c.binding().filter(player::equals).isPresent());
    }
}
