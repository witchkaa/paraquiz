package dev.paraquiz.adapter.in.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.paraquiz.adapter.in.ws.json.WireJson;
import dev.paraquiz.domain.FakeClock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** One connection without a server: a mocked session, a fake clock and a synchronous outbox. */
class ConnectionTest {

    private static final JsonMapper JSON = WireJson.mapper();

    private final FakeClock clock = new FakeClock();
    private final List<JsonNode> sent = new CopyOnWriteArrayList<>();
    private final Connection connection = new Connection(
            session(), "203.0.113.7", WsSettings.defaults(), JSON, clock, Runnable::run);

    private WebSocketSession session() {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("s1");
        when(session.isOpen()).thenReturn(true);
        try {
            doAnswer(call -> {
                        sent.add(JSON.readTree(call.<TextMessage>getArgument(0).getPayload()));
                        return null;
                    })
                    .when(session)
                    .sendMessage(any());
        } catch (java.io.IOException impossible) {
            throw new AssertionError(impossible);
        }
        return session;
    }

    /** Review R2 / ADR-0012: only a pong for a ping this server sent, once, becomes an RTT sample. */
    @Nested
    class NFR10PongsMustAnswerARealPing {

        @Test
        void aPongForAnOutstandingPingIsASample() {
            long t = clock.millis();
            connection.sendPing(t);
            clock.advanceMillis(80);
            assertThat(connection.onPong(t)).isTrue();
            assertThat(connection.minRtt()).isEqualTo(Duration.ofMillis(80));
            assertThat(sent).singleElement().satisfies(f -> assertThat(f.path("type").stringValue()).isEqualTo("sys:ping"));
        }

        @Test
        void aForgedPongWithATimeThatWasNeverSentIsIgnored() {
            long t = clock.millis();
            connection.sendPing(t);
            clock.advanceMillis(20);
            assertThat(connection.onPong(t)).isTrue(); // honest: 20 ms

            connection.sendPing(clock.millis());
            assertThat(connection.onPong(clock.millis() - 500)).isFalse(); // the attack from the review
            assertThat(connection.onPong(t - 1)).isFalse();
            assertThat(connection.minRtt()).isEqualTo(Duration.ofMillis(20));
        }

        @Test
        void aReplayedPongIsIgnored() {
            long t = clock.millis();
            connection.sendPing(t);
            clock.advanceMillis(30);
            assertThat(connection.onPong(t)).isTrue();
            clock.advanceMillis(5_000);
            assertThat(connection.onPong(t)).isFalse();
            assertThat(connection.minRtt()).isEqualTo(Duration.ofMillis(30));
        }

        @Test
        void aPongForAPingThatLeftTheWindowIsIgnored() {
            long oldest = clock.millis();
            for (int i = 0; i <= Connection.MAX_OUTSTANDING_PINGS; i++) {
                connection.sendPing(clock.millis());
                clock.advanceMillis(2_000);
            }
            assertThat(connection.onPong(oldest)).isFalse();
            assertThat(connection.minRtt()).isEqualTo(Duration.ZERO);
        }

        @Test
        void withoutPingsNoPongCountsAtAll() {
            assertThat(connection.onPong(clock.millis() - 500)).isFalse();
            assertThat(connection.minRtt()).isEqualTo(Duration.ZERO);
        }
    }
}
