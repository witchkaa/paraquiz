package dev.paraquiz.adapter.in.ws;

import static dev.paraquiz.adapter.in.ws.GameFixture.ok;
import static dev.paraquiz.adapter.in.ws.TestSocket.phase;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.paraquiz.adapter.in.ws.GameFixture.Host;
import dev.paraquiz.adapter.in.ws.GameFixture.Player;
import dev.paraquiz.application.port.in.QuizCommands;
import dev.paraquiz.domain.quiz.Quiz;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.util.ArrayList;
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
    final List<TestSocket> sockets = new ArrayList<>();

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

    @Nested
    class Nfr3BadFramesKeepTheServerAlive {

        @Test
        void garbageIsIgnoredAndTheSocketStaysUsable() {
            TestSocket socket = TestSocket.connect(port);
            sockets.add(socket);
            int mark = socket.mark();
            socket.sendRaw("this is not json");
            socket.sendRaw("[1,2,3]");
            socket.sendRaw("{\"type\":\"host:create\"}");
            JsonNode ack = socket.request("host:create", Map.of("quizId", quiz.id()));
            assertThat(ok(ack)).isTrue();
            assertThat(socket.framesSince(mark)).noneMatch(f -> f.path("result").path("ok").isBoolean()
                    && !f.path("result").path("ok").booleanValue());
        }

        @Test
        void aBinaryFrameIsIgnored() {
            TestSocket socket = TestSocket.connect(port);
            sockets.add(socket);
            socket.sendBinary(new byte[] {1, 2, 3});
            assertThat(ok(socket.request("host:create", Map.of("quizId", quiz.id())))).isTrue();
            assertThat(socket.isOpen()).isTrue();
        }

        @Test
        void anUnknownTypeIsAnsweredWithInvalidPayload() {
            TestSocket socket = TestSocket.connect(port);
            sockets.add(socket);
            int mark = socket.mark();
            socket.sendRaw("{\"type\":\"admin:drop\",\"id\":77,\"payload\":{}}");
            JsonNode result = socket.awaitAck(mark, 77);
            assertThat(result.get("ok").booleanValue()).isFalse();
            assertThat(result.get("error").stringValue()).isEqualTo("INVALID_PAYLOAD");
            assertThat(socket.isOpen()).isTrue();
        }

        @Test
        void anInvalidPayloadIsAnsweredWithInvalidPayloadAndAReason() {
            TestSocket socket = TestSocket.connect(port);
            sockets.add(socket);
            JsonNode result = socket.request("player:join", Map.of("pin", "12345", "nickname", "Ann"));
            assertThat(result.get("error").stringValue()).isEqualTo("INVALID_PAYLOAD");
            assertThat(result.get("message").stringValue()).contains("pin");
            assertThat(socket.isOpen()).isTrue();
        }

        @Test
        void anOversizedFrameClosesThatSocketWith1009Only() {
            TestSocket socket = TestSocket.connect(port);
            sockets.add(socket);
            socket.sendRaw("{\"type\":\"player:join\",\"id\":1,\"payload\":{\"pin\":\"123456\",\"nickname\":\""
                    + "x".repeat(5000) + "\"}}");
            assertThat(socket.awaitClose()).isEqualTo(1009);

            TestSocket next = TestSocket.connect(port);
            sockets.add(next);
            assertThat(ok(next.request("host:create", Map.of("quizId", quiz.id())))).isTrue();
        }

        @Test
        void anAnswerFromAnUnboundSocketIsNotAuthorized() {
            Host host = host();
            TestSocket stranger = TestSocket.connect(port);
            sockets.add(stranger);
            JsonNode result = stranger.request(
                    "player:answer", Map.of("pin", host.pin(), "questionIndex", 0, "choiceIndex", 0));
            assertThat(result.get("error").stringValue()).isEqualTo("NOT_AUTHORIZED");
        }

        @Test
        void aPlayerCannotAnswerInAnotherRoom() {
            Host first = host();
            Host second = host();
            Player ann = join(first, "Ann");
            JsonNode result = ann.socket().request(
                    "player:answer", Map.of("pin", second.pin(), "questionIndex", 0, "choiceIndex", 0));
            assertThat(result.get("error").stringValue()).isEqualTo("NOT_AUTHORIZED");
        }
    }

    @Nested
    class Nfr11RateLimit {

        private static String unknownFrame(int id) {
            return "{\"type\":\"x:y\",\"id\":" + id + ",\"payload\":{}}";
        }

        @Test
        void aBurstOverFortyIsAnsweredWithRateLimitedAndTheSocketSurvives() {
            TestSocket socket = TestSocket.connect(port);
            sockets.add(socket);
            int mark = socket.mark();
            for (int id = 1; id <= 43; id++) {
                socket.sendRaw(unknownFrame(id));
            }
            JsonNode last = socket.awaitAck(mark, 43);
            assertThat(last.get("error").stringValue()).isEqualTo("RATE_LIMITED");
            assertThat(socket.awaitAck(mark, 1).get("error").stringValue()).isEqualTo("INVALID_PAYLOAD");
            assertThat(socket.isOpen()).isTrue();
        }

        @Test
        void aSustainedFloodClosesTheSocketWith1008() {
            TestSocket socket = TestSocket.connect(port);
            sockets.add(socket);
            for (int id = 1; id <= 60 && !socket.closeCode.isDone(); id++) {
                try {
                    socket.sendRaw(unknownFrame(id));
                } catch (RuntimeException closedMeanwhile) {
                    break;
                }
            }
            assertThat(socket.awaitClose()).isEqualTo(1008);
        }
    }

    @Nested
    class Fr7Kick {

        @Test
        void aKickedPlayerIsToldAndDetachedAndTheHostSeesTheShorterList() {
            Host host = host();
            Player ann = join(host, "Ann");
            Player bob = join(host, "Bob");
            int bobMark = bob.socket().mark();
            int hostMark = host.socket().mark();

            JsonNode kicked = host.socket().request("host:kick", Map.of(
                    "pin", host.pin(), "hostToken", host.hostToken(), "playerId", bob.playerId()));
            assertThat(ok(kicked)).isTrue();

            JsonNode removed = bob.socket().await(bobMark, f -> "player:removed".equals(f.path("type").stringValue("")));
            assertThat(removed.get("payload").get("reason").stringValue()).isEqualTo("KICKED");
            host.socket().awaitState(hostMark, "host:state", p -> p.get("players").size() == 1
                    && p.get("players").get(0).get("id").stringValue().equals(ann.playerId()));

            JsonNode answer = bob.answer(0, 0);
            assertThat(answer.get("error").stringValue()).isEqualTo("NOT_AUTHORIZED");
            JsonNode rejoin = bob.socket().request(
                    "player:rejoin", Map.of("pin", host.pin(), "sessionToken", bob.sessionToken()));
            assertThat(rejoin.get("error").stringValue()).isEqualTo("NOT_AUTHORIZED");
            assertThat(bob.socket().framesSince(bobMark)).filteredOn(f -> "player:state".equals(f.path("type")
                            .stringValue("")))
                    .allMatch(f -> f.get("payload").get("totalPlayers").intValue() == 2);
        }
    }

    @Nested
    class Fr16Rejoin {

        @Test
        void aPlayerWhoReconnectsKeepsTheirScoreAndIsShownConnectedAgain() {
            Host host = host();
            Player ann = join(host, "Ann");
            Player bob = join(host, "Bob");
            int hostMark = host.socket().mark();
            host.command("host:start");
            host.socket().awaitState(hostMark, "host:state", phase("question"));
            hostMark = host.socket().mark();
            ann.answer(0, 1);
            bob.answer(0, 0);
            host.socket().awaitState(hostMark, "host:state", phase("reveal"));

            int annScore = host.socket().awaitState(0, "host:state", phase("reveal")).get("players").get(0)
                    .get("score").intValue();
            assertThat(annScore).isPositive();

            hostMark = host.socket().mark();
            ann.socket().close();
            host.socket().awaitState(hostMark, "host:state", p -> !p.get("players").get(0).get("connected")
                    .booleanValue());

            TestSocket again = TestSocket.connect(port);
            sockets.add(again);
            int mark = again.mark();
            hostMark = host.socket().mark();
            JsonNode rejoined = again.request(
                    "player:rejoin", Map.of("pin", host.pin(), "sessionToken", ann.sessionToken()));
            assertThat(ok(rejoined)).isTrue();
            assertThat(rejoined.get("playerId").stringValue()).isEqualTo(ann.playerId());
            JsonNode view = again.awaitState(mark, "player:state", phase("reveal"));
            assertThat(view.get("score").intValue()).isEqualTo(annScore);
            assertThat(view.get("lastResult").get("correct").booleanValue()).isTrue();
            host.socket().awaitState(hostMark, "host:state", p -> p.get("players").get(0).get("connected")
                    .booleanValue());
        }

        @Test
        void closingAnOldSocketAfterARejoinDoesNotMarkThePlayerDisconnected() throws Exception {
            Host host = host();
            Player ann = join(host, "Ann");
            TestSocket again = TestSocket.connect(port);
            sockets.add(again);
            assertThat(ok(again.request(
                    "player:rejoin", Map.of("pin", host.pin(), "sessionToken", ann.sessionToken())))).isTrue();
            int hostMark = host.socket().mark();
            ann.socket().close();
            host.socket().assertNone(hostMark, f -> "host:state".equals(f.path("type").stringValue(""))
                    && !f.get("payload").get("players").get(0).get("connected").booleanValue(),
                    Duration.ofMillis(300));
        }
    }

    @Test
    void aForeignOriginIsRefusedWith403AndAConfiguredOneIsAccepted() {
        assertThatThrownBy(() -> TestSocket.connect(port, Map.of("Origin", "https://evil.example")))
                .cause()
                .isInstanceOfSatisfying(WebSocketHandshakeException.class, e ->
                        assertThat(e.getResponse().statusCode()).isEqualTo(403));
        TestSocket allowed = TestSocket.connect(port, Map.of("Origin", "http://localhost:5173"));
        sockets.add(allowed);
        assertThat(allowed.isOpen()).isTrue();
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
