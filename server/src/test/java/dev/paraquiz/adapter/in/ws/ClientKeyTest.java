package dev.paraquiz.adapter.in.ws;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Review R10 end to end: with no trusted proxy (the production default) a client that sends a different
 * X-Forwarded-For with every connection is still one client for the join limit (20 per minute).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "paraquiz.trusted-proxies=")
class ClientKeyTest {

    @LocalServerPort
    int port;

    @Test
    void aSpoofedForwardedForDoesNotEscapeTheJoinRateLimit() {
        for (int i = 0; i < 20; i++) {
            try (TestSocket socket = TestSocket.connect(port, Map.of("X-Forwarded-For", "198.51.100." + i))) {
                String error = socket.request("player:join", Map.of("pin", "000000", "nickname", "Eve"))
                        .get("error").stringValue();
                assertThat(error).isEqualTo("ROOM_NOT_FOUND");
            }
        }
        try (TestSocket socket = TestSocket.connect(port, Map.of("X-Forwarded-For", "198.51.100.200"))) {
            assertThat(socket.request("player:join", Map.of("pin", "000000", "nickname", "Eve")).get("error").stringValue())
                    .isEqualTo("RATE_LIMITED");
        }
    }
}
