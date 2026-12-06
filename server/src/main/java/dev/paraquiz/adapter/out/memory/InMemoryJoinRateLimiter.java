package dev.paraquiz.adapter.out.memory;

import dev.paraquiz.application.port.out.JoinRateLimiter;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sliding-window join limit per client key (NFR-11, ADR-0012): at most {@code limit} attempts in any {@code window}.
 * A sliding window (not a fixed minute) means a burst at 0:59 and another at 1:01 cannot double the rate.
 * {@link ConcurrentHashMap#compute} makes check-and-record atomic per key; windows that empty out are dropped.
 */
public final class InMemoryJoinRateLimiter implements JoinRateLimiter {

    public static final int DEFAULT_LIMIT = 20;
    public static final Duration DEFAULT_WINDOW = Duration.ofMinutes(1);

    private final InstantSource clock;
    private final int limit;
    private final Duration window;
    private final Map<String, Deque<Instant>> attempts = new ConcurrentHashMap<>();

    public InMemoryJoinRateLimiter(InstantSource clock) {
        this(clock, DEFAULT_LIMIT, DEFAULT_WINDOW);
    }

    public InMemoryJoinRateLimiter(InstantSource clock, int limit, Duration window) {
        if (limit < 1 || window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException("limit must be >= 1 and window positive");
        }
        this.clock = clock;
        this.limit = limit;
        this.window = window;
    }

    @Override
    public boolean tryAcquire(String clientKey) {
        Instant now = clock.instant();
        Instant windowStart = now.minus(window);
        boolean[] allowed = {false};
        attempts.compute(clientKey, (key, times) -> {
            Deque<Instant> recent = times == null ? new ArrayDeque<>() : times;
            while (!recent.isEmpty() && !recent.peekFirst().isAfter(windowStart)) {
                recent.removeFirst();
            }
            if (recent.size() < limit) {
                recent.addLast(now);
                allowed[0] = true;
            }
            return recent.isEmpty() ? null : recent;
        });
        return allowed[0];
    }
}
