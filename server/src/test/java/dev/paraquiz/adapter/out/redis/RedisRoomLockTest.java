package dev.paraquiz.adapter.out.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.redis.testcontainers.RedisContainer;
import dev.paraquiz.application.port.out.RoomBusyException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class RedisRoomLockTest {

    private static final String PIN = "424242";

    @Container
    static final RedisContainer REDIS = RedisTestSupport.container();

    static RedisTestSupport.Connection connection;
    StringRedisTemplate redis;

    @BeforeAll
    static void connect() {
        connection = RedisTestSupport.connect(REDIS);
    }

    @AfterAll
    static void disconnect() {
        connection.close();
    }

    @BeforeEach
    void setUp() {
        RedisTestSupport.flushAll(connection);
        redis = connection.template();
    }

    @Nested
    class Basics {

        @Test
        void returnsTheActionResultAndReleasesTheKey() {
            var lock = new RedisRoomLock(redis);

            String result = lock.withLock(PIN, () -> {
                assertThat(redis.hasKey("lock:room:" + PIN)).isTrue();
                return "done";
            });

            assertThat(result).isEqualTo("done");
            assertThat(redis.hasKey("lock:room:" + PIN)).isFalse();
        }

        @Test
        void releasesAlsoWhenTheActionThrows() {
            var lock = new RedisRoomLock(redis);

            assertThatThrownBy(() -> lock.withLock(PIN, () -> {
                        throw new IllegalStateException("boom");
                    }))
                    .isInstanceOf(IllegalStateException.class);

            assertThat(redis.hasKey("lock:room:" + PIN)).isFalse();
        }

        @Test
        void theKeyCarriesTheLease() {
            var lock = new RedisRoomLock(redis);

            Long ttlMs = lock.withLock(PIN, () -> redis.getExpire("lock:room:" + PIN, TimeUnit.MILLISECONDS));

            assertThat(ttlMs).isBetween(1L, RedisRoomLock.DEFAULT_LEASE.toMillis());
        }

        @Test
        void givesUpWithRoomBusyWhenAnotherHolderDoesNotLetGo() {
            redis.opsForValue().set("lock:room:" + PIN, "someone-else", Duration.ofSeconds(10));
            var lock = new RedisRoomLock(redis, Duration.ofMillis(200), RedisRoomLock.DEFAULT_LEASE);
            long started = System.nanoTime();

            assertThatThrownBy(() -> lock.withLock(PIN, () -> "never")).isInstanceOf(RoomBusyException.class);

            assertThat(Duration.ofNanos(System.nanoTime() - started)).isBetween(Duration.ofMillis(190), Duration.ofSeconds(1));
            assertThat(redis.opsForValue().get("lock:room:" + PIN)).isEqualTo("someone-else");
        }

        @Test
        void differentRoomsDoNotBlockEachOther() {
            var lock = new RedisRoomLock(redis, Duration.ofMillis(100), RedisRoomLock.DEFAULT_LEASE);

            String inner = lock.withLock("111111", () -> lock.withLock("222222", () -> "both"));

            assertThat(inner).isEqualTo("both");
        }
    }

    @Nested
    class ADR0011MutualExclusion {

        /** Read-modify-write of a counter in Redis: without mutual exclusion concurrent increments get lost. */
        @Test
        void thirtyTwoVirtualThreadsLoseNoUpdate() throws Exception {
            int threads = 32;
            int incrementsEach = 10;
            redis.opsForValue().set("counter", "0");
            // every thread has its own lock instance, like separate server instances sharing one Redis
            CountDownLatch go = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
                for (int t = 0; t < threads; t++) {
                    var lock = new RedisRoomLock(redis, Duration.ofSeconds(10), RedisRoomLock.DEFAULT_LEASE);
                    futures.add(pool.submit(() -> {
                        go.await();
                        for (int i = 0; i < incrementsEach; i++) {
                            lock.withLock(PIN, () -> {
                                int value = Integer.parseInt(redis.opsForValue().get("counter"));
                                Thread.yield();
                                redis.opsForValue().set("counter", Integer.toString(value + 1));
                                return null;
                            });
                        }
                        return null;
                    }));
                }
                go.countDown();
                for (Future<?> future : futures) {
                    future.get(30, TimeUnit.SECONDS);
                }
            }

            assertThat(redis.opsForValue().get("counter")).isEqualTo(Integer.toString(threads * incrementsEach));
            assertThat(redis.hasKey("lock:room:" + PIN)).isFalse();
        }

        @Test
        void aLateFormerOwnerDoesNotReleaseTheNextOwnersLock() throws Exception {
            var shortLease = new RedisRoomLock(redis, Duration.ofSeconds(1), Duration.ofMillis(100));
            var other = new RedisRoomLock(redis, Duration.ofSeconds(2), RedisRoomLock.DEFAULT_LEASE);
            CountDownLatch slowOwnerHolds = new CountDownLatch(1);
            CountDownLatch otherHolds = new CountDownLatch(1);
            CountDownLatch slowOwnerReleased = new CountDownLatch(1);

            try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
                Future<?> slowOwner = pool.submit(() -> shortLease.withLock(PIN, () -> {
                    slowOwnerHolds.countDown();
                    // outlive the 100 ms lease and let the other instance take over
                    await(otherHolds);
                    return null;
                }));
                await(slowOwnerHolds); // otherwise "other" may win the first acquire and the scenario inverts
                Future<Boolean> stillLocked = pool.submit(() -> other.withLock(PIN, () -> {
                    otherHolds.countDown();
                    try {
                        slowOwner.get(5, TimeUnit.SECONDS); // the late owner has run its release
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                    slowOwnerReleased.countDown();
                    boolean held = Boolean.TRUE.equals(redis.hasKey("lock:room:" + PIN));
                    // and a third contender still cannot get in
                    var third = new RedisRoomLock(redis, Duration.ofMillis(150), RedisRoomLock.DEFAULT_LEASE);
                    boolean thirdBlocked;
                    try {
                        third.withLock(PIN, () -> null);
                        thirdBlocked = false;
                    } catch (RoomBusyException busy) {
                        thirdBlocked = true;
                    }
                    return held && thirdBlocked;
                }));

                assertThat(stillLocked.get(10, TimeUnit.SECONDS)).isTrue();
                assertThat(slowOwnerReleased.getCount()).isZero();
            }
            assertThat(redis.hasKey("lock:room:" + PIN)).isFalse();
        }

        private static void await(CountDownLatch latch) {
            try {
                assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }
}
