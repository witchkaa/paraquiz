package dev.paraquiz.adapter.out.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.paraquiz.application.port.out.RoomBusyException;
import dev.paraquiz.application.port.out.RoomLock;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class InMemoryRoomLockTest {

    private final RoomLock lock = new InMemoryRoomLock(Duration.ofMillis(100));

    @Test
    void returnsTheActionsValue() {
        assertThat(lock.withLock("111111", () -> 42)).isEqualTo(42);
    }

    @Test
    void serializesActionsOnTheSameRoomSoNoUpdateIsLost() throws Exception {
        RoomLock patient = new InMemoryRoomLock();
        int[] counter = {0};
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            var futures = IntStream.range(0, 2_000)
                    .mapToObj(i -> pool.submit(() -> patient.withLock("111111", () -> {
                        int read = counter[0];
                        Thread.yield();
                        counter[0] = read + 1;
                        return null;
                    })))
                    .toList();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        }
        assertThat(counter[0]).isEqualTo(2_000);
    }

    @Test
    void throwsRoomBusyWhenTheLockIsHeldLongerThanTheTimeout() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = Thread.ofVirtual().start(() -> lock.withLock("111111", () -> {
            held.countDown();
            await(release);
            return null;
        }));
        held.await();
        try {
            assertThatThrownBy(() -> lock.withLock("111111", () -> 1)).isInstanceOf(RoomBusyException.class);
            assertThat(lock.withLock("222222", () -> 2)).as("other rooms are independent").isEqualTo(2);
        } finally {
            release.countDown();
            holder.join();
        }
        assertThat(lock.withLock("111111", () -> 3)).isEqualTo(3);
    }

    @Test
    void releasesTheLockWhenTheActionThrows() {
        assertThatThrownBy(() -> lock.withLock("111111", () -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);
        Integer fromAnotherThread = java.util.concurrent.CompletableFuture
                .supplyAsync(() -> lock.withLock("111111", () -> 1))
                .join(); // would throw RoomBusyException after 100 ms if the lock had leaked
        assertThat(fromAnotherThread).isEqualTo(1);
    }

    @Test
    void isReentrantForTheSameThread() {
        assertThat(lock.withLock("111111", () -> lock.withLock("111111", () -> "nested"))).isEqualTo("nested");
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
