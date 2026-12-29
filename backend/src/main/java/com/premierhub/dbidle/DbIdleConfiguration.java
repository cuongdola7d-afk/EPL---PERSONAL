package com.premierhub.dbidle;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;

/** Clock of the match-window gate (replaced by a fake one in tests); scheduling for its refresh job. */
@Configuration
@EnableScheduling
public class DbIdleConfiguration {
    @Bean("dbIdleClock")
    Clock dbIdleClock() {
        return Clock.systemUTC();
    }
}
