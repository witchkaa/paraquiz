package dev.paraquiz.config;

import dev.paraquiz.adapter.out.redis.RedisDeadlineScheduler;
import dev.paraquiz.adapter.out.redis.RedisJoinRateLimiter;
import dev.paraquiz.adapter.out.redis.RedisRoomEventBus;
import dev.paraquiz.adapter.out.redis.RedisRoomLock;
import dev.paraquiz.adapter.out.redis.RedisRoomStore;
import dev.paraquiz.adapter.out.redis.RedisTokenRegistry;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Profile {@code redis}: stateless instances behind a load balancer, all room state in Redis (ADR-0011, NFR-9). Provides
 * the same port beans as {@link MemoryAdaptersConfig}, so {@link DomainConfig} assembles the same
 * {@code RoomInfrastructure} and use cases on top of either set. The connection ({@code spring.data.redis.*}) and the
 * {@link StringRedisTemplate} come from Spring Boot's auto-configuration.
 *
 * <p>The quiz repository is deliberately not defined here: quizzes are files (ADR-0006), the same in every profile.
 */
@Configuration(proxyBeanMethods = false)
@Profile("redis")
public class RedisAdaptersConfig {

    @Bean
    RedisRoomStore roomStore(StringRedisTemplate redis) {
        return new RedisRoomStore(redis);
    }

    @Bean
    RedisRoomLock roomLock(StringRedisTemplate redis) {
        return new RedisRoomLock(redis);
    }

    /** Closed on shutdown (AutoCloseable is inferred as the destroy method), which ends the pub/sub subscription. */
    @Bean
    RedisRoomEventBus roomEventBus(RedisConnectionFactory connectionFactory, StringRedisTemplate redis) {
        return new RedisRoomEventBus(connectionFactory, redis);
    }

    @Bean
    RedisDeadlineScheduler deadlineScheduler(StringRedisTemplate redis) {
        return new RedisDeadlineScheduler(redis);
    }

    @Bean
    RedisTokenRegistry tokenRegistry(StringRedisTemplate redis) {
        return new RedisTokenRegistry(redis);
    }

    /**
     * Join attempts per client IP per minute (ADR-0012). Configurable because a load test drives hundreds of
     * players from one IP; production keeps the default of {@value RedisJoinRateLimiter#DEFAULT_LIMIT}.
     */
    @Bean
    RedisJoinRateLimiter joinRateLimiter(
            StringRedisTemplate redis,
            @Value("${paraquiz.join-rate-limit-per-minute:" + RedisJoinRateLimiter.DEFAULT_LIMIT + "}") int limit) {
        return new RedisJoinRateLimiter(redis, limit, Duration.ofMinutes(1));
    }
}
