package dev.paraquiz.adapter.in.ws;

import static dev.paraquiz.adapter.in.ws.GameFixture.ok;
import static dev.paraquiz.adapter.in.ws.TestSocket.phase;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.paraquiz.adapter.in.ws.GameFixture.Host;
import dev.paraquiz.adapter.in.ws.GameFixture.Player;
import dev.paraquiz.adapter.in.ws.json.ContractSchemas;
import dev.paraquiz.adapter.in.ws.json.ContractSchemas.Violation;
import dev.paraquiz.adapter.in.ws.json.WireJson;
import dev.paraquiz.application.port.in.QuizCommands;
import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.quiz.Quiz;
import dev.paraquiz.domain.view.PlayerView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * ADR-0014: the guard that the hand-written Java records ARE the contract. A scripted game exercising every phase,
 * every command, error acks, a kick, a rejoin and pings is played over the real socket, and EVERY frame any client
 * received is validated against {@code messages/server-message.json} and then against its specific schema
 * ({@code views/*.json} or {@code commands/<type>.ack.json}).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ContractTest {

    private static final ContractSchemas SCHEMAS = new ContractSchemas();

    @LocalServerPort
    int port;

    @Autowired
    QuizCommands quizCommands;

    final List<TestSocket> sockets = new ArrayList<>();

    @AfterEach
    void closeSockets() {
        sockets.forEach(TestSocket::close);
    }

    private <T extends TestSocket> T track(T socket) {
        sockets.add(socket);
        return socket;
    }

    @Test
    void everyFrameOfAFullScriptedGameMatchesTheContract() {
        Quiz quiz = GameFixture.createQuiz(quizCommands);
        Host host = GameFixture.host(port, quiz.id());
        track(host.socket());
        List<Player> players = new ArrayList<>();
        for (String nickname : List.of("Ann", "Bob", "Cid", "Dan")) {
            players.add(GameFixture.join(port, host.pin(), nickname));
            track(players.getLast().socket());
        }
        Player ann = players.get(0);
        Player bob = players.get(1);
        Player cid = players.get(2);
        Player dan = players.get(3);

        // error acks of several shapes
        assertThat(ok(host.socket().request("host:create", Map.of("quizId", "no-such-quiz")))).isFalse();
        assertThat(ok(ann.socket().request("player:join", Map.of("pin", host.pin(), "nickname", "bob")))).isFalse();
        assertThat(ok(host.socket().request("host:start", Map.of("pin", host.pin(), "hostToken", "y".repeat(20)))))
                .isFalse();
        assertThat(ok(ann.socket().request("player:join", Map.of("pin", "1", "nickname", "x")))).isFalse();
        int mark = ann.socket().mark();
        ann.socket().sendRaw("{\"type\":\"nope\",\"id\":999,\"payload\":{}}");
        ann.socket().sentTypes.put(999L, "host:start"); // EmptyAck: its error branch is the generic AckError
        ann.socket().awaitAck(mark, 999);

        // kick in the lobby -> player:removed
        int danMark = dan.socket().mark();
        assertThat(ok(host.socket().request("host:kick", Map.of(
                        "pin", host.pin(), "hostToken", host.hostToken(), "playerId", dan.playerId()))))
                .isTrue();
        dan.socket().await(danMark, f -> "player:removed".equals(f.path("type").stringValue("")));

        // host:resume on a second host socket
        TestSocket secondHost = track(TestSocket.connect(port));
        assertThat(ok(secondHost.request("host:resume", host.auth()))).isTrue();

        // question 1: everyone answers -> reveal
        int hostMark = host.socket().mark();
        assertThat(ok(host.command("host:start"))).isTrue();
        host.socket().awaitState(hostMark, "host:state", phase("question"));
        hostMark = host.socket().mark();
        ann.answer(0, 1);
        assertThat(ok(ann.answer(0, 2))).isFalse(); // ALREADY_ANSWERED
        bob.answer(0, 1);
        cid.answer(0, 3);
        host.socket().awaitState(hostMark, "host:state", phase("reveal"));

        // reconnect + rejoin during reveal
        bob.socket().close();
        TestSocket bobAgain = track(TestSocket.connect(port));
        int bobMark = bobAgain.mark();
        assertThat(ok(bobAgain.request(
                        "player:rejoin", Map.of("pin", host.pin(), "sessionToken", bob.sessionToken()))))
                .isTrue();
        bobAgain.awaitState(bobMark, "player:state", phase("reveal"));
        Player bob2 = new Player(bobAgain, bob.playerId(), bob.sessionToken(), host.pin());

        // leaderboard -> question 2 (one player does not answer) -> host ends it early -> finished
        hostMark = host.socket().mark();
        host.next("reveal", 0);
        host.socket().awaitState(hostMark, "host:state", phase("leaderboard"));
        hostMark = host.socket().mark();
        host.next("leaderboard", 0);
        host.socket().awaitState(hostMark, "host:state", phase("question"));
        assertThat(ok(ann.answer(0, 1))).isFalse(); // WRONG_QUESTION
        ann.answer(1, 2);
        bob2.answer(1, 0);
        hostMark = host.socket().mark();
        host.next("question", 1);
        host.socket().awaitState(hostMark, "host:state", phase("reveal"));
        hostMark = host.socket().mark();
        host.next("reveal", 1);
        JsonNode finished = host.socket().awaitState(hostMark, "host:state", phase("finished"));
        assertThat(finished.get("analytics").isObject()).isTrue();
        assertThat(host.next("reveal", 1).get("error").stringValue()).isEqualTo("INVALID_STATE");

        // every frame, every socket
        Set<String> seenTypes = new HashSet<>();
        Set<String> seenPhases = new HashSet<>();
        int checked = 0;
        for (TestSocket socket : sockets) {
            for (JsonNode frame : socket.frames()) {
                assertValid(socket, frame);
                String type = frame.get("type").stringValue();
                seenTypes.add(type);
                if (type.endsWith(":state")) {
                    seenPhases.add(type + "/" + frame.get("payload").get("phase").stringValue());
                }
                checked++;
            }
        }
        assertThat(seenTypes).containsExactlyInAnyOrder(
                "ack", "host:state", "player:state", "player:removed", "sys:ping");
        for (String role : List.of("host:state", "player:state")) {
            for (String phase : List.of("lobby", "question", "reveal", "leaderboard", "finished")) {
                assertThat(seenPhases).contains(role + "/" + phase);
            }
        }
        assertThat(checked).isGreaterThan(50);
    }

    /** The guard has teeth: Jackson's plain defaults (upper-case phase, nulls omitted) are caught. */
    @Test
    void theSchemasRejectAViewSerialisedWithoutTheWireMapping() {
        PlayerView lobby = new PlayerView(
                PlayerView.ROLE, "123456", Phase.LOBBY, "Quiz", 1L, "p1", "Ann", 0, null, 1, -1, 2, null, null, null);
        JsonMapper plain = JsonMapper.builder()
                .changeDefaultPropertyInclusion(incl -> incl.withValueInclusion(JsonInclude.Include.NON_NULL))
                .build();
        List<Violation> violations = SCHEMAS.validate(ContractSchemas.PLAYER_VIEW, plain.valueToTree(lobby));
        assertThat(violations).extracting(Violation::keyword).contains("required", "enum");
        assertThat(SCHEMAS.validate(ContractSchemas.PLAYER_VIEW, WireJson.mapper().valueToTree(lobby))).isEmpty();
    }

    private static void assertValid(TestSocket socket, JsonNode frame) {
        List<Violation> envelope = SCHEMAS.validate(ContractSchemas.SERVER_MESSAGE, frame);
        assertThat(envelope).as("server-message: %s", frame).isEmpty();
        String type = frame.get("type").stringValue();
        switch (type) {
            case "host:state" -> assertThat(SCHEMAS.validate(ContractSchemas.HOST_VIEW, frame.get("payload")))
                    .as("host view: %s", frame)
                    .isEmpty();
            case "player:state" -> assertThat(SCHEMAS.validate(ContractSchemas.PLAYER_VIEW, frame.get("payload")))
                    .as("player view: %s", frame)
                    .isEmpty();
            case "ack" -> {
                String command = socket.sentTypes.get(frame.get("id").longValue());
                assertThat(command).as("ack for an id this client sent: %s", frame).isNotNull();
                assertThat(SCHEMAS.validate(ContractSchemas.ackSchema(command), frame.get("result")))
                        .as("%s ack: %s", command, frame)
                        .isEmpty();
            }
            default -> {
                // player:removed and sys:ping are fully specified by server-message.json
            }
        }
    }
}
