package dev.paraquiz.adapter.in.rest;

import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.adapter.in.ws.json.WireJson;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** ADR-0017 with HOST_KEY set: creating quizzes and rooms needs the key, playing does not. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "paraquiz.host-key=s3cret")
class HostKeyGuardTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = WireJson.mapper();

    @LocalServerPort
    int port;

    private HttpResponse<String> post(Map<String, String> headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/quizzes"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(QuizRestTest.VALID));
        headers.forEach(request::header);
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Nested
    class Rest {

        @Test
        void withoutTheKeyIs401NotAuthorized() throws Exception {
            HttpResponse<String> response = post(Map.of());
            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(JSON.readTree(response.body())).isEqualTo(JSON.readTree("{\"error\":\"NOT_AUTHORIZED\"}"));
        }

        @Test
        void aWrongKeyIs401() throws Exception {
            assertThat(post(Map.of("X-Host-Key", "s3cret!")).statusCode()).isEqualTo(401);
        }

        @Test
        void theKeyCreatesTheQuiz() throws Exception {
            assertThat(post(Map.of("X-Host-Key", "s3cret")).statusCode()).isEqualTo(201);
        }
    }

    @Nested
    class Socket {

        @Test
        void hostCreateNeedsTheKey() throws Exception {
            String quizId = JSON.readTree(post(Map.of("X-Host-Key", "s3cret")).body()).get("id").stringValue();
            assertThat(hostCreate(Map.of("quizId", quizId)).get("error").stringValue()).isEqualTo("NOT_AUTHORIZED");
            assertThat(hostCreate(Map.of("quizId", quizId, "hostKey", "nope")).get("error").stringValue())
                    .isEqualTo("NOT_AUTHORIZED");
            JsonNode created = hostCreate(Map.of("quizId", quizId, "hostKey", "s3cret"));
            assertThat(created.get("ok").booleanValue()).isTrue();
            assertThat(created.get("pin").stringValue()).matches("\\d{6}");
        }

        /** One command on a fresh socket; returns the ack's result. A minimal client: the ws test helpers are package-private. */
        private JsonNode hostCreate(Map<String, String> payload) throws Exception {
            CompletableFuture<JsonNode> ack = new CompletableFuture<>();
            StringBuilder partial = new StringBuilder();
            WebSocket socket = HttpClient.newHttpClient().newWebSocketBuilder()
                    .buildAsync(URI.create("ws://localhost:" + port + "/ws"), new WebSocket.Listener() {
                        @Override
                        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                            partial.append(data);
                            if (last) {
                                JsonNode frame = JSON.readTree(partial.toString());
                                partial.setLength(0);
                                if ("ack".equals(frame.path("type").stringValue(""))) {
                                    ack.complete(frame.get("result"));
                                }
                            }
                            ws.request(1);
                            return null;
                        }
                    })
                    .get(5, TimeUnit.SECONDS);
            try {
                socket.sendText(JSON.writeValueAsString(Map.of("type", "host:create", "id", 1, "payload", payload)), true)
                        .get(5, TimeUnit.SECONDS);
                return ack.get(5, TimeUnit.SECONDS);
            } finally {
                socket.abort();
            }
        }
    }
}
