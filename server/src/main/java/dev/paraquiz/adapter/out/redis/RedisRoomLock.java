package dev.paraquiz.adapter.out.redis;

import dev.paraquiz.application.port.out.RoomBusyException;
import dev.paraquiz.application.port.out.RoomLock;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * A lease per room shared by all instances (ADR-0011): {@code SET lock:room:{pin} <random token> NX PX 2000}.
 *
 * <p>Why a lease (PX) and not a plain key: an instance that dies while holding the lock must not block the room
 * forever; after {@link #DEFAULT_LEASE} the key expires and another instance can continue the game (NFR-9).
 *
 * <p>Why a random token and a Lua release: the lease can expire while its holder is still working (a GC pause, a slow
 * Redis). By then another instance may hold the lock. A plain {@code DEL} by the late former holder would free the
 * NEW holder's lock and let a third command interleave with it. The release script deletes the key only if it still
 * contains our token, atomically on the Redis side, so a late release is a no-op. (The late holder's own save can
 * still race; commands take a few milliseconds against a 2 s lease, so this is accepted rather than fenced.)
 *
 * <p>Waiting: polling with a short jittered backoff until {@link RoomLock#ACQUIRE_TIMEOUT}. Jitter keeps contending
 * instances from retrying in lock-step. Not reentrant: the use cases never nest {@code withLock} on one room.
 */
public final class RedisRoomLock implements RoomLock {

    public static final Duration DEFAULT_LEASE = Duration.ofSeconds(2);
    static final String KEY_PREFIX = "lock:room:";

    private static final long MAX_BACKOFF_MS = 20;
    private static final int TOKEN_BYTES = 16;
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final RedisScript<Long> RELEASE = new DefaultRedisScript<>(
            """
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              return redis.call('DEL', KEYS[1])
            end
            return 0
            """,
            Long.class);
    private static final System.Logger LOG = System.getLogger(RedisRoomLock.class.getName());

    private final StringRedisTemplate redis;
    private final Duration acquireTimeout;
    private final Duration lease;
    private final SecureRandom random = new SecureRandom();

    public RedisRoomLock(StringRedisTemplate redis) {
        this(redis, ACQUIRE_TIMEOUT, DEFAULT_LEASE);
    }

    public RedisRoomLock(StringRedisTemplate redis, Duration acquireTimeout, Duration lease) {
        this.redis = Objects.requireNonNull(redis, "redis");
        this.acquireTimeout = Objects.requireNonNull(acquireTimeout, "acquireTimeout");
        this.lease = Objects.requireNonNull(lease, "lease");
    }

    @Override
    public <T> T withLock(String pin, Supplier<T> action) {
        String key = key(pin);
        String token = newToken();
        if (!acquire(key, token)) {
            throw new RoomBusyException(pin);
        }
        try {
            return action.get();
        } finally {
            release(key, token);
        }
    }

    private boolean acquire(String key, String token) {
        long deadline = System.nanoTime() + acquireTimeout.toNanos();
        long backoffMs = 1;
        while (true) {
            if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, token, lease))) {
                return true;
            }
            long remainingMs = (deadline - System.nanoTime()) / 1_000_000;
            if (remainingMs <= 0) {
                return false;
            }
            try {
                Thread.sleep(Math.min(remainingMs, ThreadLocalRandom.current().nextLong(1, backoffMs + 1)));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
            backoffMs = Math.min(MAX_BACKOFF_MS, backoffMs * 2);
        }
    }

    /** Never throws: failing to release must not hide the action's own result or exception; the lease expires anyway. */
    private void release(String key, String token) {
        try {
            redis.execute(RELEASE, List.of(key), token);
        } catch (RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "could not release " + key + "; it expires after " + lease, failure);
        }
    }

    private String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }

    static String key(String pin) {
        return KEY_PREFIX + pin;
    }
}
