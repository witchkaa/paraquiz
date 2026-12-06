package dev.paraquiz.adapter.in.scheduler;

import dev.paraquiz.application.port.in.GameCommands;
import dev.paraquiz.application.port.out.DeadlineScheduler;
import java.time.InstantSource;
import java.util.Objects;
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
                game.onDeadline(pin).error().ifPresent(code ->
                        LOG.log(System.Logger.Level.DEBUG, "deadline of " + pin + ": " + code));
            } catch (RuntimeException failure) {
                // one broken room must not stop the deadlines of all the others
                LOG.log(System.Logger.Level.WARNING, "deadline of " + pin + " failed", failure);
            }
        }
    }
}
