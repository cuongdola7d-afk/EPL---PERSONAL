package com.premierhub.fanrating;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class FanRatingConfiguration {
    /** Replaceable in tests to move across the open/close boundary. */
    @Bean("fanRatingClock")
    Clock fanRatingClock() {
        return Clock.systemUTC();
    }
}
