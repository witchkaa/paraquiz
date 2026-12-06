package dev.paraquiz.adapter.out.memory;

import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.domain.FakeClock;
import java.time.Duration;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** NFR-11 / ADR-0012: 20 join attempts per minute per client, sliding window. */
class InMemoryJoinRateLimiterTest {

    private final FakeClock clock = new FakeClock();
    private final InMemoryJoinRateLimiter limiter = new InMemoryJoinRateLimiter(clock);

    private long allowed(String key, int attempts) {
        return IntStream.range(0, attempts).filter(i -> limiter.tryAcquire(key)).count();
    }

    @Test
    void allowsTwentyAttemptsPerMinuteAndRefusesTheTwentyFirst() {
        assertThat(allowed("ip", 20)).isEqualTo(20);
        assertThat(limiter.tryAcquire("ip")).isFalse();
    }

    @Test
    void countsEachClientKeySeparately() {
        allowed("a", 20);
        assertThat(limiter.tryAcquire("a")).isFalse();
        assertThat(limiter.tryAcquire("b")).isTrue();
    }

    @Test
    void theWindowSlidesAttemptsExpireOneMinuteAfterTheyWereMade() {
        allowed("ip", 10); // t = 0
        clock.advance(Duration.ofSeconds(30));
        allowed("ip", 10); // t = 30 s
        assertThat(limiter.tryAcquire("ip")).isFalse();

        clock.advance(Duration.ofSeconds(29)); // t = 59 s: nothing expired yet
        assertThat(limiter.tryAcquire("ip")).isFalse();

        clock.advance(Duration.ofSeconds(1)); // t = 60 s: the first ten expired
        assertThat(allowed("ip", 11)).isEqualTo(10);
    }

    @Test
    void aBurstAtTheEndOfAMinuteAndTheStartOfTheNextCannotDoubleTheRate() {
        clock.advance(Duration.ofSeconds(59));
        allowed("ip", 20);
        clock.advance(Duration.ofSeconds(2)); // a fixed per-minute bucket would reset here
        assertThat(limiter.tryAcquire("ip")).isFalse();
    }

    @Test
    void refusedAttemptsDoNotExtendTheBlock() {
        allowed("ip", 20);
        for (int i = 0; i < 100; i++) {
            limiter.tryAcquire("ip");
        }
        clock.advance(Duration.ofMinutes(1));
        assertThat(limiter.tryAcquire("ip")).isTrue();
    }

    @Test
    void customLimitAndWindow() {
        var custom = new InMemoryJoinRateLimiter(clock, 2, Duration.ofSeconds(10));
        assertThat(custom.tryAcquire("k")).isTrue();
        assertThat(custom.tryAcquire("k")).isTrue();
        assertThat(custom.tryAcquire("k")).isFalse();
        clock.advance(Duration.ofSeconds(10));
        assertThat(custom.tryAcquire("k")).isTrue();
    }
}
