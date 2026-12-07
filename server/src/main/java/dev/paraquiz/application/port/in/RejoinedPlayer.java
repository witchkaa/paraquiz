package dev.paraquiz.application.port.in;

/**
 * A player who resumed their session on a new connection (FR-16): the new connection epoch (review R6) and the room
 * version that contains the reconnect (review R9).
 */
public record RejoinedPlayer(String playerId, long epoch, long version) {}
