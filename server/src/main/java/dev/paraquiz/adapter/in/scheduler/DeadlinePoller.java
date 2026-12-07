package dev.paraquiz.adapter.in.scheduler;

import dev.paraquiz.application.port.in.GameCommands;
import dev.paraquiz.application.port.out.DeadlineScheduler;
import dev.paraquiz.domain.ErrorCode;
import java.time.Duration;
import java.time.InstantSource;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Closes rounds whose time is up (FR-11): every 100 ms, claims the due PINs and lets the use case tick them.
 *
 * <p>Why polling instead of one timer per room: rooms live in a shared store (ADR-0011) and any instance may die, so
 * the deadlines live there too and every instance polls them. Claiming is atomic in the scheduler and
 * {@code GameRoom.tick()} is idempotent, so two instances handling the same PIN is harmless.
 */
public final class DeadlinePoller {

    private static final System.Logger LOG = System.getLogger(DeadlinePoller.class.getName());

    /** Backoff before a deadline whose tick failed is tried again. */
    static final Duration RETRY_DELAY = Duration.ofMillis(250);

    /** Failures that say nothing about the room itself: the next attempt may well succeed. */
    private static final Set<ErrorCode> RETRYABLE = EnumSet.of(ErrorCode.ROOM_BUSY, ErrorCode.INTERNAL);

    private final DeadlineScheduler deadlines;
    private final GameCommands game;
    private final InstantSource clock;

    public DeadlinePoller(DeadlineScheduler deadlines, GameCommands game, InstantSource clock) {
        this.deadlines = Objects.requireNonNull(deadlines, "deadlines");
        this.game = Objects.requireNonNull(game, "game");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Scheduled(fixedDelayString = "${paraquiz.deadline-poll-ms:100}")
    public void poll() {
        for (String pin : deadlines.due(clock.instant())) {
            try {
                Optional<ErrorCode> error = game.onDeadline(pin).error();
                error.ifPresent(code -> LOG.log(System.Logger.Level.DEBUG, "deadline of " + pin + ": " + code));
                if (error.filter(RETRYABLE::contains).isPresent()) {
                    retryLater(pin);
                }
            } catch (RuntimeException failure) {
                // one broken room must not stop the deadlines of all the others
                LOG.log(System.Logger.Level.WARNING, "deadline of " + pin + " failed", failure);
                retryLater(pin);
            }
        }
    }

    /**
     * The claim already removed the PIN from the schedule, so a tick that did not run (lock busy, Redis hiccup) would
     * leave the round open until the host clicks (review R7). Re-arm it shortly; {@code tick()} is idempotent.
     */
    private void retryLater(String pin) {
        try {
            deadlines.schedule(pin, clock.instant().plus(RETRY_DELAY));
        } catch (RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "could not re-arm the deadline of " + pin, failure);
        }
    }
}
