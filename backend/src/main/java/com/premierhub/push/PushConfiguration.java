package com.premierhub.push;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/** The detector, sender and cleanup jobs are started by {@link PushScheduling}, only when push is enabled. */
@Configuration
public class PushConfiguration {
    @Bean("pushClock")
    Clock pushClock() { return Clock.systemUTC(); }
}
