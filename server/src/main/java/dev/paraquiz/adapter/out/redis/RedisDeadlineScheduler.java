package dev.paraquiz.adapter.out.redis;

import dev.paraquiz.application.port.out.DeadlineScheduler;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Round deadlines in the sorted set {@value #KEY}: member = PIN, score = deadline in epoch milliseconds (ADR-0011).
 * One entry per room, so rescheduling is a plain {@code ZADD} that replaces the score.
 *
 * <p>Why a Lua claim: every instance polls {@link #due(Instant)}. {@code ZRANGEBYSCORE} followed by a separate
 * {@code ZREM} would let two pollers read the same PIN before either removes it; the script does both atomically on
 * the Redis side, so each due PIN is handed to exactly one instance. ({@code GameRoom.tick()} is idempotent anyway, but
 * claiming once avoids N instances queueing on the room lock every 100 ms.) A deadline written by {@code schedule}
 * after a claim is a new member and is claimed again later, so a rescheduled round is never lost.
 *
 * <p>If the claiming instance dies before it ran the deadline, the PIN is gone from the set; the round then ends by
 * the host's {@code next} or the next answer, and the snapshot stays consistent. This is the price of at-most-once
 * claiming and is acceptable for a classroom game.
 */
public final class RedisDeadlineScheduler implements DeadlineScheduler {

    public static final String KEY = "round-deadlines";

    /** Upper bound per claim; keeps the Lua reply and {@code unpack} far below Lua's stack limit. */
    static final int MAX_CLAIM = 1_000;

    private static final byte[] CLAIM = """
            local due = redis.call('ZRANGEBYSCORE', KEYS[1], '-inf', ARGV[1], 'LIMIT', 0, ARGV[2])
            if #due > 0 then
              redis.call('ZREM', KEYS[1], unpack(due))
            end
            return due
            """.getBytes(StandardCharsets.UTF_8);

    private final StringRedisTemplate redis;

    public RedisDeadlineScheduler(StringRedisTemplate redis) {
        this.redis = Objects.requireNonNull(redis, "redis");
    }

    @Override
    public void schedule(String pin, Instant deadline) {
        redis.opsForZSet().add(KEY, pin, deadline.toEpochMilli());
    }

    @Override
    public void cancel(String pin) {
        redis.opsForZSet().remove(KEY, pin);
    }

    @Override
    public List<String> due(Instant now) {
        List<String> claimed = redis.execute((RedisCallback<List<String>>) connection -> {
            List<byte[]> raw = connection.scriptingCommands().eval(
                    CLAIM, ReturnType.MULTI, 1, bytes(KEY), bytes(Long.toString(now.toEpochMilli())), bytes(Integer.toString(MAX_CLAIM)));
            return raw == null ? List.of() : raw.stream().map(b -> new String(b, StandardCharsets.UTF_8)).toList();
        });
        return claimed == null ? List.of() : claimed;
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
