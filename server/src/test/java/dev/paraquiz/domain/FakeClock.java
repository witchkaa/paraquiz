package dev.paraquiz.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;

/** Deterministic clock: time only moves when a test calls {@link #advance(Duration)}. */
public final class FakeClock implements InstantSource {

    private Instant current;

    public FakeClock(Instant start) {
        this.current = start;
    }

    public FakeClock() {
        this(TestQuizzes.START);
    }

    @Override
    public Instant instant() {
        return current;
    }

    public void advance(Duration duration) {
        current = current.plus(duration);
    }

    public void advanceMillis(long millis) {
        advance(Duration.ofMillis(millis));
    }
}
