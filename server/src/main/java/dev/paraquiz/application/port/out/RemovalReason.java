package dev.paraquiz.application.port.out;

/** Why a player was removed from a room; mirrors {@code RemovedReasonSchema} of the contract. */
public enum RemovalReason {
    KICKED,
    ROOM_CLOSED
}
