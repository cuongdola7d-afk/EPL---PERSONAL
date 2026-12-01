package com.premierhub.minigame.grid;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
@ConditionalOnProperty(name = "premierhub.grid.enabled", havingValue = "true")
public class GridConfiguration {
    @Bean("gridClock")
    Clock gridClock() {
        return Clock.systemUTC();
    }
}
