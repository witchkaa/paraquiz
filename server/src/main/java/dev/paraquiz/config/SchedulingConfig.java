package dev.paraquiz.config;

import dev.paraquiz.adapter.in.scheduler.DeadlinePoller;
import dev.paraquiz.application.port.in.GameCommands;
import dev.paraquiz.application.port.out.DeadlineScheduler;
import java.time.InstantSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Turns on {@code @Scheduled} (the WebSocket pinger and the round-deadline poller). Profile-independent: the poller
 * works on the {@link DeadlineScheduler} port, in memory or in Redis.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class SchedulingConfig {

    @Bean
    DeadlinePoller deadlinePoller(DeadlineScheduler deadlines, GameCommands game, InstantSource clock) {
        return new DeadlinePoller(deadlines, game, clock);
    }
}
