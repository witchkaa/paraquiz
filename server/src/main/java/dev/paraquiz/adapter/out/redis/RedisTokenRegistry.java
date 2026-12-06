package dev.paraquiz.adapter.out.redis;

import dev.paraquiz.application.port.out.PlayerSession;
import dev.paraquiz.application.port.out.TokenRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Host tokens and player sessions shared by all instances, so a host or player can reconnect to any instance after a
 * reload or a failover (FR-16, FR-17, NFR-9).
 *
 * <p>Layout (all keys expire after {@link #DEFAULT_TTL}, longer than any lesson, so nothing is left behind):
 * <ul>
 *   <li>{@code host-token:{pin}} = SHA-256(host token)
 *   <li>{@code session:{SHA-256(token)}} = {@code pin:playerId}
 *   <li>{@code room-sessions:{pin}} = hash SHA-256(token) &rarr; playerId, the index that makes revocation possible
 * </ul>
 *
 * <p>Why hashes of tokens: whoever can read Redis (a backup, {@code MONITOR}, a debugging session) sees no usable
 * secret. Tokens have 192 random bits, so an unsalted fast hash is enough. Host tokens are compared with
 * {@link MessageDigest#isEqual} (constant time), so the response time does not reveal how much of a guess was right;
 * sessions are looked up by the hash as a key, where there is no prefix to learn from.
 */
public final class RedisTokenRegistry implements TokenRegistry {

    public static final Duration DEFAULT_TTL = Duration.ofHours(6);

    private static final int TOKEN_BYTES = 24;
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final HexFormat HEX = HexFormat.of();

    private final StringRedisTemplate redis;
    private final Duration ttl;
    private final SecureRandom random = new SecureRandom();

    public RedisTokenRegistry(StringRedisTemplate redis) {
        this(redis, DEFAULT_TTL);
    }

    public RedisTokenRegistry(StringRedisTemplate redis, Duration ttl) {
        this.redis = Objects.requireNonNull(redis, "redis");
        this.ttl = Objects.requireNonNull(ttl, "ttl");
    }

    @Override
    public String issueHostToken(String pin) {
        String token = newToken();
        redis.opsForValue().set(hostKey(pin), hash(token), ttl);
        return token;
    }

    @Override
    public boolean isHost(String pin, String token) {
        if (token == null) {
            return false;
        }
        String expected = redis.opsForValue().get(hostKey(pin));
        return expected != null
                && MessageDigest.isEqual(
                        expected.getBytes(StandardCharsets.US_ASCII), hash(token).getBytes(StandardCharsets.US_ASCII));
    }

    @Override
    public String issueSession(String pin, String playerId) {
        String token = newToken();
        String tokenHash = hash(token);
        redis.opsForValue().set(sessionKey(tokenHash), pin + ":" + playerId, ttl);
        redis.opsForHash().put(roomSessionsKey(pin), tokenHash, playerId);
        redis.expire(roomSessionsKey(pin), ttl);
        return token;
    }

    @Override
    public Optional<PlayerSession> resolveSession(String token) {
        if (token == null) {
            return Optional.empty();
        }
        String value = redis.opsForValue().get(sessionKey(hash(token)));
        if (value == null) {
            return Optional.empty();
        }
        int separator = value.indexOf(':');
        return Optional.of(new PlayerSession(value.substring(0, separator), value.substring(separator + 1)));
    }

    @Override
    public void revokePlayer(String pin, String playerId) {
        List<String> hashes = new ArrayList<>();
        for (Map.Entry<Object, Object> entry : redis.opsForHash().entries(roomSessionsKey(pin)).entrySet()) {
            if (playerId.equals(entry.getValue())) {
                hashes.add((String) entry.getKey());
            }
        }
        if (!hashes.isEmpty()) {
            redis.delete(hashes.stream().map(RedisTokenRegistry::sessionKey).toList());
            redis.opsForHash().delete(roomSessionsKey(pin), hashes.toArray());
        }
    }

    @Override
    public void revokeRoom(String pin) {
        List<String> keys = new ArrayList<>();
        keys.add(hostKey(pin));
        keys.add(roomSessionsKey(pin));
        for (Object tokenHash : redis.opsForHash().keys(roomSessionsKey(pin))) {
            keys.add(sessionKey((String) tokenHash));
        }
        redis.delete(keys);
    }

    private String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }

    static String hash(String token) {
        try {
            return HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("every JDK has SHA-256", impossible);
        }
    }

    static String hostKey(String pin) {
        return "host-token:" + pin;
    }

    static String sessionKey(String tokenHash) {
        return "session:" + tokenHash;
    }

    static String roomSessionsKey(String pin) {
        return "room-sessions:" + pin;
    }
}
