package dev.paraquiz.config;

import dev.paraquiz.adapter.out.memory.InMemoryDeadlineScheduler;
import dev.paraquiz.adapter.out.memory.InMemoryJoinRateLimiter;
import dev.paraquiz.adapter.out.memory.InMemoryQuizRepository;
import dev.paraquiz.adapter.out.memory.InMemoryRoomEventBus;
import dev.paraquiz.adapter.out.memory.InMemoryRoomLock;
import dev.paraquiz.adapter.out.memory.InMemoryRoomStore;
import dev.paraquiz.adapter.out.memory.InMemoryTokenRegistry;
import java.time.InstantSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Profile {@code memory} (the default): one instance, no Redis, everything in the JVM. Good for development and the
 * demo on a laptop; rooms are lost on restart.
 */
@Configuration(proxyBeanMethods = false)
@Profile("memory")
public class MemoryAdaptersConfig {

    @Bean
    InMemoryRoomStore roomStore() {
        return new InMemoryRoomStore();
    }

    @Bean
    InMemoryRoomLock roomLock() {
        return new InMemoryRoomLock();
    }

    @Bean
    InMemoryRoomEventBus roomEventBus() {
        return new InMemoryRoomEventBus();
    }

    @Bean
    InMemoryDeadlineScheduler deadlineScheduler() {
        return new InMemoryDeadlineScheduler();
    }

    @Bean
    InMemoryTokenRegistry tokenRegistry() {
        return new InMemoryTokenRegistry();
    }

    @Bean
    InMemoryJoinRateLimiter joinRateLimiter(InstantSource clock) {
        return new InMemoryJoinRateLimiter(clock);
    }

    /** Until the JSON-file adapter (T13) exists; it will replace this bean in every profile. */
    @Bean
    InMemoryQuizRepository quizRepository() {
        return new InMemoryQuizRepository();
    }
}
