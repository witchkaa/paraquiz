package dev.paraquiz.adapter.out.memory;

import dev.paraquiz.application.port.out.PlayerSession;
import dev.paraquiz.application.port.out.TokenRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Host tokens and player sessions in memory. Tokens are 24 bytes from {@link SecureRandom}, base64url (32 chars, fits
 * the contract's 16..128). Host tokens are compared with {@link MessageDigest#isEqual} (constant time) so the response
 * time does not reveal how many leading characters were right. Sessions are looked up by token as a map key; with 192
 * random bits there is no prefix to learn from hash-lookup timing.
 */
public final class InMemoryTokenRegistry implements TokenRegistry {

    private static final int TOKEN_BYTES = 24;
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private final SecureRandom random;
    private final Map<String, String> hostTokens = new ConcurrentHashMap<>();
    private final Map<String, PlayerSession> sessions = new ConcurrentHashMap<>();

    public InMemoryTokenRegistry() {
        this(new SecureRandom());
    }

    public InMemoryTokenRegistry(SecureRandom random) {
        this.random = random;
    }

    @Override
    public String issueHostToken(String pin) {
        String token = newToken();
        hostTokens.put(pin, token);
        return token;
    }

    @Override
    public boolean isHost(String pin, String token) {
        String expected = hostTokens.get(pin);
        return expected != null
                && token != null
                && MessageDigest.isEqual(
                        expected.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public String issueSession(String pin, String playerId) {
        String token = newToken();
        sessions.put(token, new PlayerSession(pin, playerId));
        return token;
    }

    @Override
    public Optional<PlayerSession> resolveSession(String token) {
        return token == null ? Optional.empty() : Optional.ofNullable(sessions.get(token));
    }

    @Override
    public void revokePlayer(String pin, String playerId) {
        sessions.values().removeIf(session -> session.pin().equals(pin) && session.playerId().equals(playerId));
    }

    @Override
    public void revokeRoom(String pin) {
        hostTokens.remove(pin);
        sessions.values().removeIf(session -> session.pin().equals(pin));
    }

    private String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }
}
