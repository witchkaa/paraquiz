package dev.paraquiz.adapter.out.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.redis.testcontainers.RedisContainer;
import java.time.Duration;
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
class RedisJoinRateLimiterTest {

    private static final String IP = "203.0.113.7";

    @Container
    static final RedisContainer REDIS = RedisTestSupport.container();

    static RedisTestSupport.Connection connection;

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
    }

    @Nested
    class NFR11JoinLimit {

        @Test
        void twentyAttemptsPerMinuteAreAllowedTheTwentyFirstIsNot() {
            var limiter = new RedisJoinRateLimiter(connection.template());

            assertThat(IntStream.range(0, 20).allMatch(i -> limiter.tryAcquire(IP))).isTrue();
            assertThat(limiter.tryAcquire(IP)).isFalse();
        }

        @Test
        void theLimitIsSharedByAllInstances() {
            var instanceA = new RedisJoinRateLimiter(connection.template());
            var instanceB = new RedisJoinRateLimiter(connection.template());

            IntStream.range(0, 10).forEach(i -> assertThat(instanceA.tryAcquire(IP)).isTrue());
            IntStream.range(0, 10).forEach(i -> assertThat(instanceB.tryAcquire(IP)).isTrue());

            assertThat(instanceA.tryAcquire(IP)).isFalse();
            assertThat(instanceB.tryAcquire(IP)).isFalse();
        }

        @Test
        void clientsAreCountedSeparately() {
            var limiter = new RedisJoinRateLimiter(connection.template(), 1, Duration.ofMinutes(1));

            assertThat(limiter.tryAcquire(IP)).isTrue();
            assertThat(limiter.tryAcquire("198.51.100.1")).isTrue();
            assertThat(limiter.tryAcquire(IP)).isFalse();
        }

        @Test
        void theCounterExpiresWithTheWindow() {
            assertThat(new RedisJoinRateLimiter(connection.template()).tryAcquire(IP)).isTrue();
            assertThat(connection.template().getExpire(RedisJoinRateLimiter.key(IP), TimeUnit.SECONDS))
                    .isBetween(55L, 60L);

            var shortWindow = new RedisJoinRateLimiter(connection.template(), 2, Duration.ofMillis(200));
            assertThat(shortWindow.tryAcquire("198.51.100.1")).isTrue();
            assertThat(shortWindow.tryAcquire("198.51.100.1")).isTrue();
            assertThat(shortWindow.tryAcquire("198.51.100.1")).isFalse();

            await().atMost(Duration.ofSeconds(2)).until(() -> shortWindow.tryAcquire("198.51.100.1"));
        }
    }
}
