package dev.paraquiz.domain.view;

/** One leaderboard row; {@code rank} uses competition ranking (1, 1, 3). */
public record LeaderboardEntry(String playerId, String nickname, int score, int rank) {}
