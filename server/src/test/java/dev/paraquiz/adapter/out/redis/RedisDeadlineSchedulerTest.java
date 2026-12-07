package dev.paraquiz.adapter.out.redis;

import static org.assertj.core.api.Assertions.assertThat;

import com.redis.testcontainers.RedisContainer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class RedisDeadlineSchedulerTest {

    private static final Instant T0 = Instant.parse("2026-12-06T10:00:00Z");

    @Container
    static final RedisContainer REDIS = RedisTestSupport.container();

    static RedisTestSupport.Connection connectionA;
    static RedisTestSupport.Connection connectionB;
    RedisDeadlineScheduler schedulerA;
    RedisDeadlineScheduler schedulerB;

    @BeforeAll
    static void connect() {
        connectionA = RedisTestSupport.connect(REDIS);
        connectionB = RedisTestSupport.connect(REDIS);
    }

    @AfterAll
    static void disconnect() {
        connectionA.close();
        connectionB.close();
    }

    @BeforeEach
    void setUp() {
        RedisTestSupport.flushAll(connectionA);
        schedulerA = new RedisDeadlineScheduler(connectionA.template());
        schedulerB = new RedisDeadlineScheduler(connectionB.template());
    }

    @Nested
    class Basics {

        @Test
        void nothingIsDueBeforeTheDeadlineAndItIsDueExactlyAtIt() {
            schedulerA.schedule("111111", T0.plusMillis(500));

            assertThat(schedulerA.due(T0.plusMillis(499))).isEmpty();
            assertThat(schedulerA.due(T0.plusMillis(500))).containsExactly("111111");
        }

        @Test
        void aClaimedPinIsNotReturnedAgain() {
            schedulerA.schedule("111111", T0);

            assertThat(schedulerA.due(T0)).containsExactly("111111");
            assertThat(schedulerA.due(T0.plusSeconds(60))).isEmpty();
        }

        @Test
        void duePinsComeEarliestFirst() {
            schedulerA.schedule("333333", T0.plusMillis(30));
            schedulerA.schedule("111111", T0.plusMillis(10));
            schedulerA.schedule("222222", T0.plusMillis(20));
            schedulerA.schedule("999999", T0.plusSeconds(10));

            assertThat(schedulerA.due(T0.plusSeconds(1))).containsExactly("111111", "222222", "333333");
        }

        @Test
        void rescheduleReplacesTheDeadline() {
            schedulerA.schedule("111111", T0);
            schedulerB.schedule("111111", T0.plusSeconds(20));

            assertThat(schedulerA.due(T0.plusSeconds(10))).isEmpty();
            assertThat(schedulerA.due(T0.plusSeconds(20))).containsExactly("111111");
        }

        @Test
        void cancelRemovesTheDeadline() {
            schedulerA.schedule("111111", T0);

            schedulerB.cancel("111111");

            assertThat(schedulerA.due(T0.plusSeconds(10))).isEmpty();
        }

        @Test
        void aRoundScheduledAfterAClaimIsClaimedAgain() {
            schedulerA.schedule("111111", T0);
            assertThat(schedulerA.due(T0)).containsExactly("111111");

            schedulerA.schedule("111111", T0.plusSeconds(30)); // next question

            assertThat(schedulerB.due(T0.plusSeconds(30))).containsExactly("111111");
        }

        @Test
        void aClaimIsBoundedAndTheRestFollowsInTheNextPoll() {
            int total = RedisDeadlineScheduler.MAX_CLAIM + 5;
            IntStream.range(0, total).forEach(i -> schedulerA.schedule("%06d".formatted(i), T0.plusMillis(i)));

            assertThat(schedulerA.due(T0.plusSeconds(60))).hasSize(RedisDeadlineScheduler.MAX_CLAIM);
            assertThat(schedulerA.due(T0.plusSeconds(60))).hasSize(5);
        }
    }

    @Nested
    class ADR0011ExactlyOneClaimer {

        @Test
        void twoInstancesPollingConcurrentlyClaimEveryDuePinExactlyOnce() throws Exception {
            int pins = 500;
            for (int i = 0; i < pins; i++) {
                schedulerA.schedule("%06d".formatted(i), T0.plusMillis(i));
            }
            List<String> claimedByA = new ArrayList<>();
            List<String> claimedByB = new ArrayList<>();
            // Lockstep: both pollers ask for the same "now" at every step. Free-running pollers were flaky on the slow
            // GitHub runner: one finished all 550 steps before the other started, so "both competed" failed.
            CyclicBarrier step = new CyclicBarrier(2);

            try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
                Future<?> a = pool.submit(() -> poll(schedulerA, step, pins, claimedByA));
                Future<?> b = pool.submit(() -> poll(schedulerB, step, pins, claimedByB));
                a.get(30, TimeUnit.SECONDS);
                b.get(30, TimeUnit.SECONDS);
            }

            List<String> all = new ArrayList<>(claimedByA);
            all.addAll(claimedByB);
            assertThat(all).hasSize(pins).doesNotHaveDuplicates();
            assertThat(claimedByA).as("both pollers actually competed").isNotEmpty();
            assertThat(claimedByB).as("both pollers actually competed").isNotEmpty();
        }

        /** Advances "now" 1 ms per step, in lockstep with the other poller, so both race for every due deadline. */
        private static Void poll(RedisDeadlineScheduler scheduler, CyclicBarrier step, int pins, List<String> sink)
                throws Exception {
            for (int now = 0; now < pins + 50; now++) {
                step.await(10, TimeUnit.SECONDS);
                sink.addAll(scheduler.due(T0.plusMillis(now)));
            }
            return null;
        }
    }
}
