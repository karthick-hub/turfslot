package com.turfslot.common;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;
import java.time.ZoneId;

@Configuration
public class TimeConfig {

    /**
     * Inject Clock instead of calling Instant.now() directly:
     * tests can pass a fixed time, and slot times are compared in IST (turfs are in India),
     * not in whatever timezone the server happens to run.
     */
    @Bean
    Clock clock() {
        return Clock.system(ZoneId.of("Asia/Kolkata"));
    }

    /**
     * Background jobs (hold expiry, refunds, outbox relay, swap offers). Switched off in tests
     * (src/test/resources/application.properties) so jobs can't change data under an assertion;
     * tests call the job methods directly instead.
     */
    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
    static class SchedulingOn { }
}
