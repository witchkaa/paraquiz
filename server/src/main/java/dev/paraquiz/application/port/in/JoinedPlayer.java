package dev.paraquiz.application.port.in;

/** A player who joined: their id and the session token used to rejoin after a reload (FR-16). */
public record JoinedPlayer(String playerId, String sessionToken) {}
