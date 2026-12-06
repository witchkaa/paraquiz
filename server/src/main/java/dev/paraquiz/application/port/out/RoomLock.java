package dev.paraquiz.application.port.out;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * Mutual exclusion per room across all instances (ADR-0011): the load-modify-save of a command must not interleave with
 * another command on the same room, or one of the two updates is lost.
 */
public interface RoomLock {

    /** How long {@link #withLock} waits before giving up. */
    Duration ACQUIRE_TIMEOUT = Duration.ofSeconds(2);

    /**
     * Runs {@code action} while holding the lock of {@code pin} and releases it afterwards, also on exceptions.
     *
     * @throws RoomBusyException if the lock is not acquired within {@link #ACQUIRE_TIMEOUT}
     */
    <T> T withLock(String pin, Supplier<T> action);
}
