package dev.paraquiz.config;

import dev.paraquiz.application.GameService;
import dev.paraquiz.application.HostKey;
import dev.paraquiz.application.QuizService;
import dev.paraquiz.application.RoomInfrastructure;
import dev.paraquiz.application.port.out.DeadlineScheduler;
import dev.paraquiz.application.port.out.JoinRateLimiter;
import dev.paraquiz.application.port.out.QuizRepository;
import dev.paraquiz.application.port.out.RoomEventBus;
import dev.paraquiz.application.port.out.RoomLock;
import dev.paraquiz.application.port.out.RoomStore;
import dev.paraquiz.application.port.out.TokenRegistry;
import java.security.SecureRandom;
import java.time.InstantSource;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Profile-independent beans: the clock, randomness and the use cases. The ports they need come from the active adapter
 * profile ({@link MemoryAdaptersConfig} or the Redis one).
 */
@Configuration(proxyBeanMethods = false)
public class DomainConfig {

    /** The one real clock (ADR-0005); everything else receives it injected. */
    @Bean
    InstantSource instantSource() {
        return InstantSource.system();
    }

    /** PINs from a CSPRNG: a predictable PIN sequence would let an attacker guess the next room. */
    @Bean
    RandomGenerator pinRandom() {
        return new SecureRandom();
    }

    @Bean
    RoomInfrastructure roomInfrastructure(
            RoomStore store,
            RoomLock lock,
            RoomEventBus events,
            DeadlineScheduler deadlines,
            TokenRegistry tokens,
            JoinRateLimiter joinLimiter) {
        return new RoomInfrastructure(store, lock, events, deadlines, tokens, joinLimiter);
    }

    @Bean
    GameService gameService(
            QuizRepository quizzes,
            RoomInfrastructure rooms,
            InstantSource clock,
            RandomGenerator pinRandom,
            @Value("${paraquiz.max-players-per-room:1000}") int maxPlayersPerRoom,
            HostKey hostKey) {
        return new GameService(
                quizzes, rooms, clock, pinRandom, () -> UUID.randomUUID().toString(), maxPlayersPerRoom, hostKey);
    }

    @Bean
    QuizService quizService(QuizRepository quizzes, InstantSource clock, HostKey hostKey, JoinRateLimiter limiter) {
        return new QuizService(quizzes, clock, () -> UUID.randomUUID().toString(), hostKey, limiter);
    }

    /** {@code paraquiz.host-key} ({@code HOST_KEY}); empty (the default) disables the check (ADR-0017). */
    @Bean
    HostKey hostKey(@Value("${paraquiz.host-key:}") String hostKey) {
        return HostKey.of(hostKey);
    }
}
