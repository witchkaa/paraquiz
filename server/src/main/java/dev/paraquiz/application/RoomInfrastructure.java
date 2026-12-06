package dev.paraquiz.application;

import dev.paraquiz.application.port.out.DeadlineScheduler;
import dev.paraquiz.application.port.out.JoinRateLimiter;
import dev.paraquiz.application.port.out.RoomEventBus;
import dev.paraquiz.application.port.out.RoomLock;
import dev.paraquiz.application.port.out.RoomStore;
import dev.paraquiz.application.port.out.TokenRegistry;
import java.util.Objects;

/**
 * The driven ports a running room needs, grouped so that switching memory and Redis (one Spring profile) swaps exactly
 * this set.
 */
public record RoomInfrastructure(
        RoomStore store,
        RoomLock lock,
        RoomEventBus events,
        DeadlineScheduler deadlines,
        TokenRegistry tokens,
        JoinRateLimiter joinLimiter) {

    public RoomInfrastructure {
        Objects.requireNonNull(store, "store");
        Objects.requireNonNull(lock, "lock");
        Objects.requireNonNull(events, "events");
        Objects.requireNonNull(deadlines, "deadlines");
        Objects.requireNonNull(tokens, "tokens");
        Objects.requireNonNull(joinLimiter, "joinLimiter");
    }
}
