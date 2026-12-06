package dev.paraquiz.adapter.in.ws;

import static dev.paraquiz.adapter.in.ws.GameFixture.ok;
import static dev.paraquiz.adapter.in.ws.TestSocket.phase;
import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.adapter.in.ws.GameFixture.Host;
import dev.paraquiz.adapter.in.ws.GameFixture.Player;
import dev.paraquiz.application.port.in.QuizCommands;
import dev.paraquiz.domain.quiz.Quiz;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.JsonNode;

/**
 * Server time under test control: the whole server (views, pings, token buckets, deadlines) reads a frozen clock, so
 * RTT, compensation and deadlines are exact numbers instead of timing-dependent ranges. The periodic pinger is slowed
 * down so that only the ping sent on connect matters.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "paraquiz.ws.ping-interval-ms=600000")
class LatencyAndDeadlineTest {

    @TestConfiguration
    static class Clock {
        @Bean
        @Primary
        ManualClock manualClock() {
            return new ManualClock(Instant.parse("2026-12-06T10:00:00Z"));
        }
    }

    @LocalServerPort
    int port;

    @Autowired
    QuizCommands quizCommands;

    @Autowired
    ManualClock clock;

    @Autowired
    InstantSource injected;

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

    private Player joinWithManualPong(Host host, String nickname) {
        TestSocket socket = TestSocket.connect(port).manualPong();
        sockets.add(socket);
        int mark = socket.mark();
        JsonNode ack = socket.request("player:join", Map.of("pin", host.pin(), "nickname", nickname));
        assertThat(ok(ack)).as(ack.toString()).isTrue();
        String playerId = ack.get("playerId").stringValue();
        socket.awaitState(mark, "player:state", p -> playerId.equals(p.get("playerId").stringValue()));
        return new Player(socket, playerId, ack.get("sessionToken").stringValue(), host.pin());
    }

    @Test
    void theServerRunsOnTheInjectedClock() {
        assertThat(injected).isSameAs(clock);
    }

    /** NFR-10 / ADR-0012: a 300 ms RTT buys 300 ms; without pongs there is nothing to compensate. */
    @Test
    void theMinimumRttIsSubtractedFromTheResponseTime() {
        Host host = GameFixture.host(port, quiz.id());
        sockets.add(host.socket());
        Player fast = joinWithManualPong(host, "Fast");
        Player slow = joinWithManualPong(host, "Slow");

        JsonNode ping = slow.socket().await(0, f -> "sys:ping".equals(f.path("type").stringValue("")));
        long t = ping.get("payload").get("t").longValue();
        assertThat(t).isEqualTo(clock.millis());
        clock.advance(Duration.ofMillis(300));
        slow.socket().sendRaw("{\"type\":\"sys:pong\",\"payload\":{\"t\":" + t + "}}");

        int fastMark = fast.socket().mark();
        int slowMark = slow.socket().mark();
        assertThat(ok(host.command("host:start"))).isTrue();
        fast.socket().awaitState(fastMark, "player:state", phase("question"));
        slow.socket().awaitState(slowMark, "player:state", phase("question"));

        clock.advance(Duration.ofMillis(1000));
        fastMark = fast.socket().mark();
        slowMark = slow.socket().mark();
        assertThat(ok(fast.answer(0, 1))).isTrue();
        assertThat(ok(slow.answer(0, 1))).isTrue();

        JsonNode fastResult = fast.socket().awaitState(fastMark, "player:state", phase("reveal")).get("lastResult");
        JsonNode slowResult = slow.socket().awaitState(slowMark, "player:state", phase("reveal")).get("lastResult");
        assertThat(fastResult.get("responseTimeMs").longValue()).isEqualTo(1000);
        assertThat(slowResult.get("responseTimeMs").longValue()).isEqualTo(700);
        assertThat(slowResult.get("pointsGained").intValue()).isGreaterThan(fastResult.get("pointsGained").intValue());
    }

    /** FR-11: the poller closes a round nobody finished once its deadline (limit + grace + max compensation) passed. */
    @Test
    void theDeadlinePollerClosesTheRoundWhenTimeIsUp() throws InterruptedException {
        Host host = GameFixture.host(port, quiz.id());
        sockets.add(host.socket());
        Player ann = joinWithManualPong(host, "Ann");
        join(host, "Bob");
        int hostMark = host.socket().mark();
        host.command("host:start");
        host.socket().awaitState(hostMark, "host:state", phase("question"));
        ann.answer(0, 1);

        hostMark = host.socket().mark();
        clock.advance(Duration.ofMillis(5_000 + 700)); // before limit + 250 ms grace + 500 ms max compensation
        host.socket().assertNone(hostMark, f -> f.path("payload").path("phase").stringValue("").equals("reveal"),
                Duration.ofMillis(400));

        clock.advance(Duration.ofMillis(100));
        JsonNode reveal = host.socket().awaitState(hostMark, "host:state", phase("reveal"));
        assertThat(reveal.get("answeredCount").intValue()).isEqualTo(1);
    }

    private void join(Host host, String nickname) {
        sockets.add(joinWithManualPong(host, nickname).socket());
    }
}
