package dev.paraquiz.application.port.in;

/**
 * A player who joined: their id, the session token used to rejoin after a reload (FR-16), the connection epoch the
 * joining socket holds (review R6) and the room version that first contains the player (review R9: an older state
 * without the player is stale, a newer one without them means they were removed).
 */
public record JoinedPlayer(String playerId, String sessionToken, long epoch, long version) {}
