package dev.paraquiz.adapter.in.rest;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Client-side routes load the app; real 404s stay 404s. Uses the test-classpath {@code static/index.html}. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SpaFallbackTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @LocalServerPort
    int port;

    private HttpResponse<String> get(String path) throws Exception {
        return HTTP.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/play", "/play/123456", "/host/game/123456", "/host/quizzes/new"})
    void clientRoutesServeIndexHtml(String path) throws Exception {
        HttpResponse<String> response = get(path);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("spa-test-index");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/assets/missing.js", "/favicon-missing.ico", "/api/nope", "/api/quizzes/x/y"})
    void missingFilesAndUnknownApiPathsAre404(String path) throws Exception {
        HttpResponse<String> response = get(path);
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).doesNotContain("spa-test-index");
    }

    @Test
    void theApiStillWins() throws Exception {
        assertThat(get("/api/health").body()).contains("\"ok\":true");
    }

    @Test
    void routeClassification() {
        assertThat(SpaFallbackResourceResolver.isClientRoute("play/123456")).isTrue();
        assertThat(SpaFallbackResourceResolver.isClientRoute("")).isTrue();
        assertThat(SpaFallbackResourceResolver.isClientRoute("assets/index-abc.js")).isFalse();
        assertThat(SpaFallbackResourceResolver.isClientRoute("api")).isFalse();
        assertThat(SpaFallbackResourceResolver.isClientRoute("ws")).isFalse();
        assertThat(SpaFallbackResourceResolver.isClientRoute("apiary")).isTrue();
    }
}
