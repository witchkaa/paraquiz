package dev.paraquiz.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns on {@code @Scheduled}: the WebSocket pinger and the round-deadline poller. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class SchedulingConfig {}
