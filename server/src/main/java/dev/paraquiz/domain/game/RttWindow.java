package dev.paraquiz.domain.game;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;

/**
 * Sliding window of the last {@code size} round-trip times of one connection (NFR-10, ADR-0012).
 *
 * <p>Why the minimum and not the mean: a client can delay its {@code sys:pong} to inflate the RTT and earn more
 * compensation, but it cannot make a packet arrive faster than the network allows. The minimum is therefore the one
 * statistic a cheater cannot push up. Negative samples (clock glitches) are ignored and never evict real ones.
 *
 * <p>Not thread-safe: one window belongs to one connection and is touched by that connection's handler only.
 */
public final class RttWindow {

    private final int size;
    private final Deque<Duration> samples;

    /** @param size how many recent samples to keep, at least 1 */
    public RttWindow(int size) {
        if (size < 1) {
            throw new IllegalArgumentException("size must be >= 1, got " + size);
        }
        this.size = size;
        this.samples = new ArrayDeque<>(size);
    }

    /** Records a sample; negative samples are ignored. */
    public void add(Duration sample) {
        if (sample.isNegative()) {
            return;
        }
        if (samples.size() == size) {
            samples.removeFirst();
        }
        samples.addLast(sample);
    }

    /** The smallest sample in the window, or {@link Duration#ZERO} when there is none. */
    public Duration min() {
        return samples.stream().min(Comparator.naturalOrder()).orElse(Duration.ZERO);
    }
}
