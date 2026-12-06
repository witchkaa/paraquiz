package dev.paraquiz.adapter.out.redis;

import dev.paraquiz.application.port.out.JoinRateLimiter;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * Join attempts per client key (the IP), counted in Redis so that the limit holds across all instances behind the load
 * balancer (NFR-11, ADR-0012): an attacker guessing PINs cannot multiply the rate by hitting different instances.
 *
 * <p>Fixed window: {@code INCR join-rate:{clientKey}} and, on the first attempt of a window, {@code PEXPIRE}. Both run in
 * one Lua script: with two separate commands a crash between them would leave a counter without expiry and lock the
 * client out forever. A fixed window allows up to twice the limit around a window boundary (unlike the in-memory
 * sliding window); for 20 attempts against 10^6 PINs that is irrelevant and it costs one round-trip per join.
 */
public final class RedisJoinRateLimiter implements JoinRateLimiter {

    public static final int DEFAULT_LIMIT = 20;
    public static final Duration DEFAULT_WINDOW = Duration.ofMinutes(1);

    private static final RedisScript<Long> INCREMENT = new DefaultRedisScript<>(
            """
            local attempts = redis.call('INCR', KEYS[1])
            if attempts == 1 then
              redis.call('PEXPIRE', KEYS[1], ARGV[1])
            end
            return attempts
            """,
            Long.class);

    private final StringRedisTemplate redis;
    private final int limit;
    private final Duration window;

    public RedisJoinRateLimiter(StringRedisTemplate redis) {
        this(redis, DEFAULT_LIMIT, DEFAULT_WINDOW);
    }

    public RedisJoinRateLimiter(StringRedisTemplate redis, int limit, Duration window) {
        if (limit < 1 || window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException("limit must be >= 1 and window positive");
        }
        this.redis = Objects.requireNonNull(redis, "redis");
        this.limit = limit;
        this.window = window;
    }

    @Override
    public boolean tryAcquire(String clientKey) {
        Long attempts = redis.execute(INCREMENT, List.of(key(clientKey)), Long.toString(window.toMillis()));
        return attempts != null && attempts <= limit;
    }

    static String key(String clientKey) {
        return "join-rate:" + clientKey;
    }
}
