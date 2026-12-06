package dev.paraquiz.application.port.out;

import java.time.Instant;
import java.util.List;

/**
 * Round deadlines shared by all instances (ADR-0011: a sorted set {@code round-deadlines}). A poller on every instance
 * calls {@link #due(Instant)} and runs {@code GameCommands.onDeadline} for each PIN; {@code GameRoom.tick()} is
 * idempotent, so a PIN handled twice is harmless.
 */
public interface DeadlineScheduler {

    /** Sets (or replaces) the deadline of {@code pin}. */
    void schedule(String pin, Instant deadline);

    /** Removes the deadline of {@code pin}, if any. */
    void cancel(String pin);

    /** Claims and returns the PINs whose deadline is {@code <= now}; a claimed PIN is not returned again. */
    List<String> due(Instant now);
}
