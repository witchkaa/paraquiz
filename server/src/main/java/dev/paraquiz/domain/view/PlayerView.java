package dev.paraquiz.domain.view;

import dev.paraquiz.domain.Phase;

/**
 * Full personalised snapshot for one player (ADR-0004), mirrors {@code views/player-view.json}.
 *
 * <p>NFR-1 by construction: there is no component that could carry the key during a round. {@link #question()} is a
 * {@link PlayerQuestion} (no key, no choice texts) and {@link #lastResult()} is {@code null} until the round closes.
 *
 * @param role always {@code "player"}
 * @param rank {@code null} in the lobby
 * @param questionIndex {@code -1} before the first question
 * @param question {@code null} outside QUESTION and REVEAL
 * @param myAnswer the choice this player picked in the current round, {@code null} if none
 * @param lastResult outcome of the last closed round; {@code null} in LOBBY and QUESTION
 */
public record PlayerView(
        String role,
        String pin,
        Phase phase,
        String quizTitle,
        long serverNow,
        String playerId,
        String nickname,
        int score,
        Integer rank,
        int totalPlayers,
        int questionIndex,
        int totalQuestions,
        PlayerQuestion question,
        Integer myAnswer,
        AnswerResult lastResult) {

    public static final String ROLE = "player";

    public PlayerView {
        if (!ROLE.equals(role)) {
            throw new IllegalArgumentException("role must be " + ROLE);
        }
    }
}
