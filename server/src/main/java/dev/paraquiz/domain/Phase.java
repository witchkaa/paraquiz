package dev.paraquiz.domain;

/**
 * The game state machine (plan §4): {@code LOBBY -> QUESTION -> REVEAL -> LEADERBOARD -> QUESTION ... -> FINISHED}.
 * The wire format is lowercase; turning the constant into {@code "lobby"} is the adapter's job.
 */
public enum Phase {
    LOBBY,
    QUESTION,
    REVEAL,
    LEADERBOARD,
    FINISHED
}
