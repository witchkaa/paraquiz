package dev.paraquiz.adapter.in.ws;

import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.adapter.in.ws.json.WireJson;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A protocol client on the JDK {@link WebSocket} (server rules: no Spring client in the tests, so the server is seen
 * exactly as a browser sees it). Records every raw frame; waits only for frames received AFTER a mark (CLAUDE.md:
 * "since index" rule), so a stale snapshot can never satisfy a wait.
 */
final class TestSocket implements WebSocket.Listener, AutoCloseable {

    static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final JsonMapper JSON = WireJson.mapper();
    /** One HttpClient per socket keeps tests isolated from each other's transport state. */
    private final HttpClient http = HttpClient.newHttpClient();
    private static final AtomicLong IPS = new AtomicLong();

    final List<String> raw = new CopyOnWriteArrayList<>();
    private final List<JsonNode> frames = new CopyOnWriteArrayList<>();
    private final StringBuilder partial = new StringBuilder();
    private final AtomicLong ids = new AtomicLong();
    /** Command type of every id sent through {@link #send}, so acks can be checked against their own schema. */
    final Map<Long, String> sentTypes = new ConcurrentHashMap<>();
    final CompletableFuture<Integer> closeCode = new CompletableFuture<>();
    private volatile boolean autoPong = true;
    private WebSocket socket;
    /** Why the socket ended, for failure messages: CI only showed "Output closed" without a cause. */
    private volatile String closeInfo = "open";

    /** Connects with a fresh fake client IP, so the join rate limit of one test does not leak into another. */
    static TestSocket connect(int port) {
        long n = IPS.incrementAndGet();
        String ip = "10." + ((n >> 16) & 255) + "." + ((n >> 8) & 255) + "." + (n & 255);
        return connect(port, Map.of("X-Forwarded-For", ip + ", 172.16.0.1"));
    }

    static TestSocket connect(int port, Map<String, String> headers) {
        TestSocket client = new TestSocket();
        WebSocket.Builder builder = client.http.newWebSocketBuilder().connectTimeout(TIMEOUT);
        headers.forEach(builder::header);
        client.socket = builder.buildAsync(URI.create("ws://localhost:" + port + "/ws"), client)
                .orTimeout(TIMEOUT.toSeconds(), TimeUnit.SECONDS)
                .join();
        return client;
    }

    TestSocket manualPong() {
        autoPong = false;
        return this;
    }

    // ---- listener ----------------------------------------------------------------------------------------------------

    @Override
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
        synchronized (partial) {
            partial.append(data);
            if (last) {
                String text = partial.toString();
                partial.setLength(0);
                raw.add(text);
                JsonNode frame = JSON.readTree(text);
                frames.add(frame);
                if (autoPong && "sys:ping".equals(frame.path("type").stringValue(""))) {
                    // Never block inside a Listener callback (JDK WebSocket contract): queue the pong and return.
                    enqueueText("{\"type\":\"sys:pong\",\"payload\":{\"t\":"
                            + frame.path("payload").path("t").longValue() + "}}");
                }
            }
        }
        webSocket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
        closeInfo = "closed by server: " + statusCode + " " + reason;
        closeCode.complete(statusCode);
        return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error) {
        closeInfo = "client error: " + error;
        closeCode.complete(-1);
    }

    // ---- sending -----------------------------------------------------------------------------------------------------

    /**
     * Sends are chained on one future: the JDK WebSocket allows one pending send at a time, and the pong is sent from
     * the listener thread, which must not block. The first version called {@code join()} inside {@code onText}; it
     * passed on a 14-core laptop and broke the transport ("Output closed") on the 4-vCPU GitHub runner.
     */
    private CompletableFuture<?> sendChain = CompletableFuture.completedFuture(null);

    private synchronized CompletableFuture<?> enqueueText(String text) {
        sendChain = sendChain.handle((ok, error) -> null).thenCompose(ignored -> socket.sendText(text, true));
        return sendChain;
    }

    private synchronized CompletableFuture<?> enqueueBinary(byte[] bytes) {
        sendChain = sendChain.handle((ok, error) -> null)
                .thenCompose(ignored -> socket.sendBinary(ByteBuffer.wrap(bytes), true));
        return sendChain;
    }

    void sendRaw(String text) {
        try {
            enqueueText(text).orTimeout(TIMEOUT.toSeconds(), TimeUnit.SECONDS).join();
        } catch (RuntimeException e) {
            throw new AssertionError("send failed (" + closeInfo + ", " + raw.size() + " frames received, last: "
                    + (raw.isEmpty() ? "-" : raw.getLast()) + ")", e);
        }
    }

    void sendBinary(byte[] bytes) {
        enqueueBinary(bytes).orTimeout(TIMEOUT.toSeconds(), TimeUnit.SECONDS).join();
    }

    /** Sends a command and returns its id. */
    long send(String type, Map<String, ?> payload) {
        long id = ids.incrementAndGet();
        sentTypes.put(id, type);
        sendRaw(JSON.writeValueAsString(Map.of("type", type, "id", id, "payload", payload)));
        return id;
    }

    /** Sends a command and waits for its ack's {@code result}. */
    JsonNode request(String type, Map<String, ?> payload) {
        int mark = mark();
        long id = send(type, payload);
        return awaitAck(mark, id);
    }

    JsonNode awaitAck(int from, long id) {
        return await(from, f -> "ack".equals(f.path("type").stringValue("")) && f.path("id").longValue() == id)
                .get("result");
    }

    // ---- receiving ---------------------------------------------------------------------------------------------------

    int mark() {
        return frames.size();
    }

    List<JsonNode> framesSince(int from) {
        return List.copyOf(frames.subList(from, frames.size()));
    }

    List<JsonNode> frames() {
        return List.copyOf(frames);
    }

    JsonNode await(int from, Predicate<JsonNode> predicate) {
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        int index = from;
        while (System.nanoTime() < deadline) {
            while (index < frames.size()) {
                JsonNode frame = frames.get(index++);
                if (predicate.test(frame)) {
                    return frame;
                }
            }
            Thread.onSpinWait();
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
        throw new AssertionError("no matching frame since " + from + "; got " + framesSince(from));
    }

    /** The first {@code type} state since {@code from} whose payload matches. */
    JsonNode awaitState(int from, String type, Predicate<JsonNode> payload) {
        return await(from, f -> type.equals(f.path("type").stringValue("")) && payload.test(f.get("payload")))
                .get("payload");
    }

    static Predicate<JsonNode> phase(String phase) {
        return p -> phase.equals(p.path("phase").stringValue(""));
    }

    /** Asserts that nothing matching arrives within {@code window}. */
    void assertNone(int from, Predicate<JsonNode> predicate, Duration window) throws InterruptedException {
        Thread.sleep(window.toMillis());
        assertThat(framesSince(from)).noneMatch(predicate);
    }

    boolean isOpen() {
        return !socket.isOutputClosed() && !closeCode.isDone();
    }

    int awaitClose() {
        return closeCode.orTimeout(TIMEOUT.toSeconds(), TimeUnit.SECONDS).join();
    }

    @Override
    public void close() {
        if (!socket.isOutputClosed()) {
            socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
        }
        socket.abort();
        http.close();
    }
}
