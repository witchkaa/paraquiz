package dev.paraquiz.adapter.out.memory;

import dev.paraquiz.application.port.out.RoomBusyException;
import dev.paraquiz.application.port.out.RoomLock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * One {@link ReentrantLock} per PIN with a bounded wait, the single-JVM counterpart of {@code SET NX PX} in Redis.
 * Reentrant, so a use case may nest a second {@code withLock} on the same room without deadlocking itself.
 *
 * <p>Locks are never removed: one small object per PIN ever created, which is fine for the single-instance profile.
 */
public final class InMemoryRoomLock implements RoomLock {

    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final Duration timeout;

    public InMemoryRoomLock() {
        this(ACQUIRE_TIMEOUT);
    }

    public InMemoryRoomLock(Duration timeout) {
        this.timeout = timeout;
    }

    @Override
    public <T> T withLock(String pin, Supplier<T> action) {
        ReentrantLock lock = locks.computeIfAbsent(pin, key -> new ReentrantLock());
        if (!acquire(lock)) {
            throw new RoomBusyException(pin);
        }
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }

    private boolean acquire(ReentrantLock lock) {
        try {
            return lock.tryLock(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
