package dev.paraquiz.domain.game;

import java.time.Duration;

/**
 * How much of an answer's wall-clock time the server forgives for network latency (NFR-10, ADR-0012).
 *
 * <p>{@code compensation = min(fanoutDelay + minRtt, MAX)}. Each part is clamped at zero first so a negative value
 * (clock glitch, forged sample) can never cancel out a legitimate one. The cap is what makes cheating pointless: an
 * attacker who inflates their RTT gains at most {@link #MAX}, exactly what an honest player on a slow network gets.
 */
public final class LatencyCompensation {

    /** Upper bound of the compensation. */
    public static final Duration MAX = Duration.ofMillis(500);

    /** Extra time after the displayed end of a round in which an answer still counts (ADR-0005). */
    public static final Duration LATE_GRACE = Duration.ofMillis(250);

    private LatencyCompensation() {}

    /**
     * @param fanoutDelay time between the round start and the moment the question left the server for this player
     * @param minRtt the minimum round-trip time of the player's recent pings ({@link RttWindow#min()})
     * @return {@code min(max(fanoutDelay, 0) + max(minRtt, 0), MAX)}
     */
    public static Duration compensation(Duration fanoutDelay, Duration minRtt) {
        Duration sum = nonNegative(fanoutDelay).plus(nonNegative(minRtt));
        return sum.compareTo(MAX) > 0 ? MAX : sum;
    }

    static Duration clampToRange(Duration compensation) {
        return compensation.compareTo(MAX) > 0 ? MAX : nonNegative(compensation);
    }

    private static Duration nonNegative(Duration duration) {
        return duration.isNegative() ? Duration.ZERO : duration;
    }
}
