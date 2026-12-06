package dev.paraquiz.adapter.out.memory;

import dev.paraquiz.application.port.out.RoomStore;
import dev.paraquiz.domain.game.GameRoomSnapshot;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Rooms in a map. Snapshots are immutable values, so storing the reference is as safe as serializing them. */
public final class InMemoryRoomStore implements RoomStore {

    private final Map<String, GameRoomSnapshot> rooms = new ConcurrentHashMap<>();

    @Override
    public Optional<GameRoomSnapshot> load(String pin) {
        return Optional.ofNullable(rooms.get(pin));
    }

    @Override
    public void save(GameRoomSnapshot snapshot) {
        rooms.put(snapshot.pin(), snapshot);
    }

    @Override
    public void delete(String pin) {
        rooms.remove(pin);
    }

    @Override
    public boolean exists(String pin) {
        return rooms.containsKey(pin);
    }
}
