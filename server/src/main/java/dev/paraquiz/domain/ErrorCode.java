package dev.paraquiz.domain;

/**
 * Every reason a command can be refused. Mirrors {@code ErrorCodeSchema} in {@code packages/shared} one-to-one so the
 * adapters can put the name straight into an {@code ack}. Domain failures are values, never exceptions.
 */
public enum ErrorCode {
    INVALID_PAYLOAD,
    QUIZ_NOT_FOUND,
    ROOM_NOT_FOUND,
    ROOM_FULL,
    GAME_ALREADY_STARTED,
    NICKNAME_TAKEN,
    NOT_AUTHORIZED,
    INVALID_STATE,
    NO_PLAYERS,
    ALREADY_ANSWERED,
    TOO_LATE,
    WRONG_QUESTION,
    KICKED,
    RATE_LIMITED,
    /** The room lock was not acquired in time; safe to retry with a small backoff (review R5). */
    ROOM_BUSY,
    INTERNAL
}
