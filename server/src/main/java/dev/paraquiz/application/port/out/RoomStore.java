package dev.paraquiz.application.port.out;

import dev.paraquiz.domain.game.GameRoomSnapshot;
import java.util.Optional;

/**
 * Where rooms live between commands. Instances are stateless (ADR-0011): every command loads the snapshot, applies the
 * domain command and saves the result while holding the room's {@link RoomLock}.
 */
public interface RoomStore {

    Optional<GameRoomSnapshot> load(String pin);

    void save(GameRoomSnapshot snapshot);

    void delete(String pin);

    boolean exists(String pin);
}
