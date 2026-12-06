package dev.paraquiz.adapter.in.ws;

import static dev.paraquiz.adapter.in.ws.GameFixture.ok;
import static dev.paraquiz.adapter.in.ws.TestSocket.phase;
import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.adapter.in.ws.GameFixture.Host;
import dev.paraquiz.adapter.in.ws.GameFixture.Player;
import dev.paraquiz.application.port.in.QuizCommands;
import dev.paraquiz.domain.quiz.Quiz;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

/** The game over the real {@code /ws} endpoint with JDK WebSocket clients (memory profile). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GameSocketIntegrationTest {

    @LocalServerPort
    int port;

    @Autowired
    QuizCommands quizCommands;

    Quiz quiz;
    final List<TestSocket> sockets = new java.util.ArrayList<>();

    @BeforeEach
    void createQuiz() {
        quiz = GameFixture.createQuiz(quizCommands);
    }

    @AfterEach
    void closeSockets() {
        sockets.forEach(TestSocket::close);
    }

    private Host host() {
        Host host = GameFixture.host(port, quiz.id());
        sockets.add(host.socket());
        return host;
    }

    private Player join(Host host, String nickname) {
        Player player = GameFixture.join(port, host.pin(), nickname);
        sockets.add(player.socket());
        return player;
    }

    @Nested
    class FullGame {

        @Test
        void hostAndThreePlayersPlayTwoQuestionsToTheEnd() {
            Host host = host();
            Player ann = join(host, "Ann");
            Player bob = join(host, "Bob");
            Player cid = join(host, "Cid");
            List<Player> players = List.of(ann, bob, cid);

            int hostMark = host.socket().mark();
            List<Integer> marks = players.stream().map(p -> p.socket().mark()).toList();
            assertThat(ok(host.command("host:start"))).isTrue();
            host.socket().awaitState(hostMark, "host:state", phase("question"));
            for (int i = 0; i < players.size(); i++) {
                JsonNode view = players.get(i).socket().awaitState(marks.get(i), "player:state", phase("question"));
                assertThat(view.get("question").get("choicesCount").intValue()).isEqualTo(4);
            }

            // all answer -> the round closes by itself (FR-11)
            hostMark = host.socket().mark();
            int annMark = ann.socket().mark();
            assertThat(ok(ann.answer(0, 1))).isTrue();
            assertThat(ok(bob.answer(0, 1))).isTrue();
            assertThat(ok(cid.answer(0, 0))).isTrue();
            JsonNode reveal = host.socket().awaitState(hostMark, "host:state", phase("reveal"));
            assertThat(reveal.get("reveal").get("correctIndex").intValue()).isEqualTo(1);
            assertThat(reveal.get("reveal").get("counts").toString()).isEqualTo("[1,2,0,0]");
            JsonNode annReveal = ann.socket().awaitState(annMark, "player:state", phase("reveal"));
            assertThat(annReveal.get("lastResult").get("correct").booleanValue()).isTrue();
            assertThat(annReveal.get("score").intValue()).isPositive();

            // a second answer is refused
            assertThat(ann.answer(0, 1).get("error").stringValue()).isEqualTo("INVALID_STATE");

            hostMark = host.socket().mark();
            assertThat(ok(host.command("host:next"))).isTrue();
            host.socket().awaitState(hostMark, "host:state", phase("leaderboard"));

            hostMark = host.socket().mark();
            assertThat(ok(host.command("host:next"))).isTrue();
            host.socket().awaitState(hostMark, "host:state", p -> p.get("questionIndex").intValue() == 1);

            hostMark = host.socket().mark();
            assertThat(ok(ann.answer(1, 2))).isTrue();
            assertThat(ok(bob.answer(1, 0))).isTrue();
            assertThat(ok(cid.answer(1, 2))).isTrue();
            host.socket().awaitState(hostMark, "host:state", phase("reveal"));

            hostMark = host.socket().mark();
            int bobMark = bob.socket().mark();
            assertThat(ok(host.command("host:next"))).isTrue();
            JsonNode finished = host.socket().awaitState(hostMark, "host:state", phase("finished"));
            assertThat(finished.get("analytics").get("participants").intValue()).isEqualTo(3);
            assertThat(finished.get("leaderboard").get(0).get("nickname").stringValue()).isEqualTo("Ann");
            JsonNode bobFinal = bob.socket().awaitState(bobMark, "player:state", phase("finished"));
            assertThat(bobFinal.get("rank").intValue()).isBetween(2, 3);
        }
    }

    @Nested
    class Nfr1NoKeyDuringQuestion {

        @Test
        void noPlayerStateDuringAQuestionContainsCorrectIndex() {
            Host host = host();
            Player ann = join(host, "Ann");
            Player bob = join(host, "Bob");
            int annMark = ann.socket().mark();
            host.command("host:start");
            ann.socket().awaitState(annMark, "player:state", phase("question"));
            int afterAnswer = ann.socket().mark();
            ann.answer(0, 1); // own answer recorded (myAnswer set), still no key
            ann.socket().awaitState(afterAnswer, "player:state", p -> p.get("myAnswer").intValue() == 1);
            int hostMark = host.socket().mark();
            bob.answer(0, 2);
            host.socket().awaitState(hostMark, "host:state", phase("reveal"));

            for (TestSocket socket : List.of(ann.socket(), bob.socket())) {
                for (String frame : socket.raw) {
                    if (frame.contains("\"player:state\"") && frame.contains("\"phase\":\"question\"")) {
                        assertThat(frame).doesNotContain("correctIndex");
                    }
                }
            }
            assertThat(ann.socket().raw).anyMatch(f -> f.contains("\"phase\":\"question\""));
        }
    }

    @Test
    void hostResumeOnANewSocketGetsTheCurrentState() {
        Host host = host();
        join(host, "Ann");
        TestSocket second = TestSocket.connect(port);
        sockets.add(second);
        int mark = second.mark();
        assertThat(ok(second.request("host:resume", host.auth()))).isTrue();
        JsonNode state = second.awaitState(mark, "host:state", phase("lobby"));
        assertThat(state.get("players")).hasSize(1);

        JsonNode bad = second.request("host:resume", Map.of("pin", host.pin(), "hostToken", "x".repeat(32)));
        assertThat(bad.get("error").stringValue()).isEqualTo("NOT_AUTHORIZED");
    }
}
