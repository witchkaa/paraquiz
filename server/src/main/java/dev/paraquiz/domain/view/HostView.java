package dev.paraquiz.domain.view;

import dev.paraquiz.domain.Phase;
import java.util.List;

/**
 * Full personalised snapshot for the host (ADR-0004), mirrors {@code views/host-view.json}.
 *
 * @param role always {@code "host"} (the contract's discriminator)
 * @param serverNow the server clock in epoch ms, so the client can correct its countdown for clock skew
 * @param questionIndex {@code -1} before the first question
 * @param question {@code null} outside QUESTION and REVEAL
 * @param reveal {@code null} outside REVEAL
 * @param analytics {@code null} outside FINISHED
 */
public record HostView(
        String role,
        String pin,
        Phase phase,
        String quizTitle,
        long serverNow,
        List<PlayerSummary> players,
        int questionIndex,
        int totalQuestions,
        HostQuestion question,
        int answeredCount,
        RevealInfo reveal,
        List<LeaderboardEntry> leaderboard,
        GameAnalytics analytics) {

    public static final String ROLE = "host";

    public HostView {
        if (!ROLE.equals(role)) {
            throw new IllegalArgumentException("role must be " + ROLE);
        }
        players = List.copyOf(players);
        leaderboard = List.copyOf(leaderboard);
    }
}
