package dev.paraquiz.domain.game;

import java.time.Duration;

/**
 * Points for one answer (FR-13): 1000 for an instant correct answer, falling linearly to 500 at the time limit, plus a
 * streak bonus of +100 per consecutive correct answer capped at +500.
 *
 * <p>Why integer arithmetic: the formula has exact {@code .5} cases (e.g. 6667 ms of 10 s gives 666.65). Doing it in
 * {@code double} makes the rounding depend on binary representation; integer nanoseconds make it exact and portable.
 */
public final class Scoring {

    public static final int MAX_POINTS = 1000;
    public static final int STREAK_STEP = 100;
    public static final int MAX_STREAK_BONUS = 500;

    private Scoring() {}

    /**
     * @param correct whether the answer matched the key; incorrect answers always score 0
     * @param elapsed server-measured (compensated) response time; clamped to {@code [0, limit]}
     * @param limit the question's time limit
     * @param streak consecutive correct answers including this one (1 = first)
     * @return {@code round(1000 * (1 - clamp(elapsed / limit, 0, 1) / 2)) + min(streak - 1, 5) * 100}, or 0
     */
    public static int points(boolean correct, Duration elapsed, Duration limit, int streak) {
        if (!correct) {
            return 0;
        }
        return speedPoints(elapsed, limit) + streakBonus(streak);
    }

    private static int speedPoints(Duration elapsed, Duration limit) {
        long limitNanos = limit.toNanos();
        if (limitNanos <= 0) {
            return MAX_POINTS;
        }
        // compare as Durations first: toNanos() overflows for absurdly long durations
        long elapsedNanos = elapsed.isNegative() ? 0 : elapsed.compareTo(limit) >= 0 ? limitNanos : elapsed.toNanos();
        // points = (1000 * L - 500 * e) / L, rounded half up: floor((2n + L) / 2L)
        long numerator = MAX_POINTS * limitNanos - (MAX_POINTS / 2) * elapsedNanos;
        return (int) ((2 * numerator + limitNanos) / (2 * limitNanos));
    }

    private static int streakBonus(int streak) {
        return Math.clamp(streak - 1L, 0, MAX_STREAK_BONUS / STREAK_STEP) * STREAK_STEP;
    }
}
