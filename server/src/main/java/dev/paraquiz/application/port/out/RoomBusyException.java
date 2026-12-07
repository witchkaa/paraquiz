package dev.paraquiz.application.port.out;

import java.io.Serial;

/**
 * The room lock could not be acquired in time. An infrastructure failure (overload, a crashed lock holder whose lease
 * has not expired yet), not a game rule, so it is an exception; the use cases translate it to the retryable
 * {@code ROOM_BUSY} (review R5: as {@code INTERNAL} nobody retried it and a room stayed one player short).
 */
public final class RoomBusyException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public RoomBusyException(String pin) {
        super("room " + pin + " is busy");
    }
}
