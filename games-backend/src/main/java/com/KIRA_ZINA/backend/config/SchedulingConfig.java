package com.KIRA_ZINA.backend.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Explicit scheduler for {@code @Scheduled} room ticks and WebSocket presence
 * grace tasks. Defining it under the conventional {@code taskScheduler} name
 * keeps the standard "scheduling-" pool even when
 * {@code @EnableWebSocketMessageBroker} contributes its own broker heartbeat
 * scheduler bean, and keeps graceful-shutdown behavior unchanged.
 */
@Configuration
public class SchedulingConfig {

    @Bean(name = "taskScheduler")
    public ThreadPoolTaskScheduler taskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("scheduling-");
        return scheduler;
    }
}
