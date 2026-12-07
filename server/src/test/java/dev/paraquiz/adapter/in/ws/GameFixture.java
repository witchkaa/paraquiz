package dev.paraquiz.adapter.in.ws;

import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.application.port.in.QuizCommands;
import dev.paraquiz.application.port.in.QuizDraft;
import dev.paraquiz.domain.quiz.Question;
import dev.paraquiz.domain.quiz.Quiz;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Scripted steps of a game over real sockets, shared by the integration and contract tests. */
final class GameFixture {

    /** Two questions; the keys are 1 and 2. */
    static Quiz createQuiz(QuizCommands quizzes) {
        return quizzes.createQuiz(new QuizDraft("Fixture quiz", List.of(
                        new Question("2 + 2?", List.of("3", "4", "5", "22"), 1, 5),
                        new Question("Capital of Ukraine?", List.of("Lviv", "Odesa", "Kyiv"), 2, 5))))
                .orElseThrow();
    }

    record Host(TestSocket socket, String pin, String hostToken) {
        Map<String, String> auth() {
            return Map.of("pin", pin, "hostToken", hostToken);
        }

        JsonNode command(String type) {
            return socket.request(type, auth());
        }

        /** host:next from the screen the host sees: {@code question | reveal | leaderboard} of {@code questionIndex}. */
        JsonNode next(String expectedPhase, int expectedQuestionIndex) {
            return socket.request("host:next", Map.of(
                    "pin", pin,
                    "hostToken", hostToken,
                    "expectedPhase", expectedPhase,
                    "expectedQuestionIndex", expectedQuestionIndex));
        }
    }

    record Player(TestSocket socket, String playerId, String sessionToken, String pin) {
        JsonNode answer(int questionIndex, int choiceIndex) {
            return socket.request(
                    "player:answer", Map.of("pin", pin, "questionIndex", questionIndex, "choiceIndex", choiceIndex));
        }
    }

    static Host host(int port, String quizId) {
        TestSocket socket = TestSocket.connect(port);
        int mark = socket.mark();
        JsonNode ack = socket.request("host:create", Map.of("quizId", quizId));
        assertThat(ack.get("ok").booleanValue()).as(ack.toString()).isTrue();
        String pin = ack.get("pin").stringValue();
        socket.awaitState(mark, "host:state", TestSocket.phase("lobby"));
        return new Host(socket, pin, ack.get("hostToken").stringValue());
    }

    static Player join(int port, String pin, String nickname) {
        TestSocket socket = TestSocket.connect(port);
        int mark = socket.mark();
        JsonNode ack = socket.request("player:join", Map.of("pin", pin, "nickname", nickname));
        assertThat(ack.get("ok").booleanValue()).as(ack.toString()).isTrue();
        String playerId = ack.get("playerId").stringValue();
        socket.awaitState(mark, "player:state", p -> playerId.equals(p.get("playerId").stringValue()));
        return new Player(socket, playerId, ack.get("sessionToken").stringValue(), pin);
    }

    static boolean ok(JsonNode ackResult) {
        return ackResult.get("ok").booleanValue();
    }

    private GameFixture() {}
}
