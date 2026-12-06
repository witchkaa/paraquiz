package dev.paraquiz.domain.view;

/** A player as the host sees them in the lobby and the player list. */
public record PlayerSummary(String id, String nickname, int score, boolean connected) {}
