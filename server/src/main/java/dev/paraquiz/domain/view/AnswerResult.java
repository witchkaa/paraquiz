package dev.paraquiz.domain.view;

/**
 * A player's outcome of the last closed round (FR-12). The only player-facing carrier of the correct answer, so it is
 * {@code null} in {@link PlayerView} while a round is running (NFR-1).
 *
 * @param responseTimeMs the compensated, server-measured response time (ADR-0012), {@code null} if the player did not
 *     answer
 */
public record AnswerResult(boolean correct, int pointsGained, int streak, int correctIndex, Long responseTimeMs) {}
