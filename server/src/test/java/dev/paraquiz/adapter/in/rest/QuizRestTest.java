package dev.paraquiz.adapter.in.rest;

import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.adapter.in.ws.json.ContractSchemas;
import dev.paraquiz.adapter.in.ws.json.WireJson;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** FR-1..FR-3 over real HTTP; every success body is checked against the REST contract. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class QuizRestTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = WireJson.mapper();
    private static final ContractSchemas SCHEMAS = new ContractSchemas();

    static final String VALID = """
            {"title":"  Capitals  ","questions":[
              {"text":"Capital of France?","choices":["Paris","Rome"],"correctIndex":0,"timeLimitSec":20}]}""";

    @LocalServerPort
    int port;

    record Response(int status, JsonNode body) {}

    private Response get(String path) throws IOException, InterruptedException {
        var response = HTTP.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
                HttpResponse.BodyHandlers.ofString());
        return new Response(response.statusCode(), JSON.readTree(response.body()));
    }

    /** A fresh client address per request (the test context trusts loopback as a proxy), so the creation limit of one test does not leak into another. */
    private static final AtomicInteger CLIENTS = new AtomicInteger();

    private Response post(String body) throws IOException, InterruptedException {
        return post(body, "application/json", "10.200." + (CLIENTS.incrementAndGet() / 250) + "." + (CLIENTS.get() % 250));
    }

    private Response post(String body, String contentType, String client) throws IOException, InterruptedException {
        var response = HTTP.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/quizzes"))
                        .header("Content-Type", contentType)
                        .header("X-Forwarded-For", client)
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        return new Response(response.statusCode(), JSON.readTree(response.body()));
    }

    @Test
    void healthNamesTheInstance() throws Exception {
        Response health = get("/api/health");
        assertThat(health.status()).isEqualTo(200);
        assertThat(health.body().get("ok").booleanValue()).isTrue();
        // ${random.uuid} is re-evaluated on every resolution, so compare two answers, not the property
        String instance = health.body().get("instance").stringValue();
        assertThat(instance).isNotBlank();
        assertThat(get("/api/health").body().get("instance").stringValue()).isEqualTo(instance);
    }

    @Nested
    class Fr3CreateQuiz {

        @Test
        void aValidQuizIsStoredTrimmedAndReturnedAs201() throws Exception {
            Response created = post(VALID);
            assertThat(created.status()).isEqualTo(201);
            assertThat(SCHEMAS.validate("rest/quiz.json", created.body())).isEmpty();
            assertThat(created.body().get("title").stringValue()).isEqualTo("Capitals");
            assertThat(created.body().get("createdAt").stringValue()).matches("\\d{4}-\\d\\d-\\d\\dT.*\\.\\d{3}Z");

            String id = created.body().get("id").stringValue();

            Response list = get("/api/quizzes");
            assertThat(list.body().isArray()).isTrue();
            list.body().forEach(summary -> assertThat(SCHEMAS.validate("rest/quiz-summary.json", summary)).isEmpty());
            assertThat(list.body()).anySatisfy(s -> {
                assertThat(s.get("id").stringValue()).isEqualTo(id);
                assertThat(s.get("questionCount").intValue()).isEqualTo(1);
            });
        }

        @Test
        void aSchemaViolationIs400WithZodLikeIssues() throws Exception {
            Response bad = post("{\"title\":\"T\",\"questions\":[{\"text\":\"Q\",\"choices\":[\"a\"],"
                    + "\"correctIndex\":0,\"timeLimitSec\":2}]}");
            assertThat(bad.status()).isEqualTo(400);
            assertThat(bad.body().get("error").stringValue()).isEqualTo("INVALID_PAYLOAD");
            assertThat(bad.body().get("issues")).anySatisfy(issue -> {
                assertThat(issue.get("code").stringValue()).isEqualTo("too_small");
                assertThat(issue.get("path").toString()).isEqualTo("[\"questions\",0,\"choices\"]");
            });
            assertThat(bad.body().get("issues")).anySatisfy(issue ->
                    assertThat(issue.get("path").toString()).isEqualTo("[\"questions\",0,\"timeLimitSec\"]"));
        }

        @Test
        void aMissingFieldIsReportedAtItsOwnPath() throws Exception {
            Response bad = post("{\"questions\":[]}");
            assertThat(bad.status()).isEqualTo(400);
            assertThat(bad.body().get("issues")).anySatisfy(issue -> {
                assertThat(issue.get("code").stringValue()).isEqualTo("invalid_type");
                assertThat(issue.get("path").toString()).isEqualTo("[\"title\"]");
            });
        }

        @Test
        void aKeyOutsideTheChoicesIsRejectedLikeTheZodRefine() throws Exception {
            Response bad = post("{\"title\":\"T\",\"questions\":[{\"text\":\"Q\",\"choices\":[\"a\",\"b\"],"
                    + "\"correctIndex\":2,\"timeLimitSec\":10}]}");
            assertThat(bad.status()).isEqualTo(400);
            assertThat(bad.body().get("issues").get(0).get("code").stringValue()).isEqualTo("custom");
            assertThat(bad.body().get("issues").get(0).get("path").toString())
                    .isEqualTo("[\"questions\",0,\"correctIndex\"]");
        }

        @Test
        void blankTextsAfterTrimmingAreRejected() throws Exception {
            Response bad = post("{\"title\":\"   \",\"questions\":[{\"text\":\" \",\"choices\":[\"a\",\"  \"],"
                    + "\"correctIndex\":0,\"timeLimitSec\":10}]}");
            assertThat(bad.status()).isEqualTo(400);
            assertThat(bad.body().get("issues").toString())
                    .contains("[\"title\"]")
                    .contains("[\"questions\",0,\"text\"]")
                    .contains("[\"questions\",0,\"choices\",1]");
        }

        @Test
        void malformedJsonIs400() throws Exception {
            Response bad = post("{nope");
            assertThat(bad.status()).isEqualTo(400);
            assertThat(bad.body().get("error").stringValue()).isEqualTo("INVALID_PAYLOAD");
        }

        @Test
        void aBodyOver100KbIsRefused() throws Exception {
            Response bad = post("{\"title\":\"" + "x".repeat(QuizController.MAX_BODY_BYTES) + "\",\"questions\":[]}");
            assertThat(bad.status()).isEqualTo(413);
            assertThat(bad.body().get("error").stringValue()).isEqualTo("INVALID_PAYLOAD");
        }
    }

    /** Review R4: abuse limits of quiz creation. */
    @Nested
    class Fr3CreationLimits {

        @Test
        void aNonJsonContentTypeIs415SoCrossSiteFormsCannotCreateQuizzes() throws Exception {
            for (String type : new String[] {"text/plain", "application/x-www-form-urlencoded", "multipart/form-data; boundary=x"}) {
                Response refused = post(VALID, type, "10.201.0.1");
                assertThat(refused.status()).as(type).isEqualTo(415);
                assertThat(refused.body().get("error").stringValue()).isEqualTo("INVALID_PAYLOAD");
            }
            assertThat(post(VALID, "application/json; charset=utf-8", "10.201.0.2").status()).isEqualTo(201);
        }

        @Test
        void theTwentyFirstAttemptOfOneClientInAMinuteIs429() throws Exception {
            String client = "10.202.0.1";
            for (int i = 0; i < 20; i++) {
                assertThat(post("{}", "application/json", client).status()).isEqualTo(400); // counted before the body
            }
            Response limited = post(VALID, "application/json", client);
            assertThat(limited.status()).isEqualTo(429);
            assertThat(limited.body()).isEqualTo(JSON.readTree("{\"error\":\"RATE_LIMITED\"}"));
            assertThat(post(VALID, "application/json", "10.202.0.2").status()).isEqualTo(201);
        }
    }

    /** Review R1 / NFR-1: there is no way to read a stored quiz, i.e. its answer key, over HTTP. */
    @Test
    void aStoredQuizCannotBeFetchedWithItsKey() throws Exception {
        String id = post(VALID).body().get("id").stringValue();
        var response = HTTP.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/quizzes/" + id)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).doesNotContain("correctIndex").doesNotContain("Capital of France");
        assertThat(get("/api/quizzes").body().toString()).doesNotContain("correctIndex");
    }
}
