package dev.paraquiz.adapter.in.ws;

import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.view.PlayerQuestion;
import dev.paraquiz.domain.view.PlayerView;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Load-test finding (docs/ai-log/06): only push a player:state when the phone would show something new. */
class PlayerScreenDedupTest {

    private static PlayerView view(Phase phase, long serverNow, int totalPlayers, Integer myAnswer) {
        PlayerQuestion question = phase == Phase.QUESTION ? new PlayerQuestion("Q?", 4, 20, 1_000, 21_000) : null;
        return new PlayerView(PlayerView.ROLE, "123456", phase, "Quiz", serverNow, "p1", "Alice", 0,
                phase == Phase.LOBBY ? null : 1, totalPlayers, phase == Phase.LOBBY ? -1 : 0, 3, question, myAnswer, null);
    }

    @Test
    void firstViewIsAlwaysSent() {
        assertThat(Connection.samePlayerScreen(null, view(Phase.LOBBY, 1, 1, null))).isFalse();
    }

    @Nested
    class DuringAQuestion {
        @Test
        void anotherPlayersAnswerChangesNothingOnMyPhone() {
            assertThat(Connection.samePlayerScreen(view(Phase.QUESTION, 5, 300, null), view(Phase.QUESTION, 9, 300, null)))
                    .isTrue();
        }

        @Test
        void myOwnAnswerIsSent() {
            assertThat(Connection.samePlayerScreen(view(Phase.QUESTION, 5, 300, null), view(Phase.QUESTION, 9, 300, 2)))
                    .isFalse();
        }

        @Test
        void aPlayerCountChangeOutsideTheLobbyIsSent() {
            assertThat(Connection.samePlayerScreen(view(Phase.QUESTION, 5, 300, null), view(Phase.QUESTION, 9, 299, null)))
                    .isFalse();
        }
    }

    @Nested
    class InTheLobby {
        @Test
        void otherPlayersJoiningAreNotPushedToEveryPhone() {
            assertThat(Connection.samePlayerScreen(view(Phase.LOBBY, 5, 10, null), view(Phase.LOBBY, 9, 11, null))).isTrue();
        }

        @Test
        void theGameStartingIsSent() {
            assertThat(Connection.samePlayerScreen(view(Phase.LOBBY, 5, 10, null), view(Phase.QUESTION, 9, 10, null)))
                    .isFalse();
        }
    }
}
