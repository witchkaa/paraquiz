package dev.paraquiz.adapter.in.ws;

import java.time.Duration;
import java.time.Instant;

/**
 * Per-connection message rate limit (ADR-0012: 20 msg/s, burst 40).
 *
 * <p>Why a token bucket and not a fixed window: a client legitimately bursts (rejoin + pong + answer right after a
 * reconnect) but must not sustain a flood; the bucket allows the burst and then exactly the steady rate. Time is passed
 * in, so tests need no sleeping. Not thread-safe: Tomcat delivers the frames of one session sequentially.
 */
final class TokenBucket {

    private final double ratePerSecond;
    private final double capacity;
    private double tokens;
    private Instant last;

    TokenBucket(double ratePerSecond, int burst, Instant now) {
        if (ratePerSecond <= 0 || burst < 1) {
            throw new IllegalArgumentException("rate and burst must be positive");
        }
        this.ratePerSecond = ratePerSecond;
        this.capacity = burst;
        this.tokens = burst;
        this.last = now;
    }

    /** Takes one token if available. */
    boolean tryAcquire(Instant now) {
        if (now.isAfter(last)) {
            double elapsedSec = Duration.between(last, now).toNanos() / 1e9;
            tokens = Math.min(capacity, tokens + elapsedSec * ratePerSecond);
            last = now;
        }
        if (tokens >= 1) {
            tokens -= 1;
            return true;
        }
        return false;
    }
}
