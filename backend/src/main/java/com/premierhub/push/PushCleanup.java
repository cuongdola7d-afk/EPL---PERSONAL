package com.premierhub.push;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** Daily retention: events, their deliveries and processed match states older than 30 days. */
@Component
public class PushCleanup {
    private static final Logger log = LoggerFactory.getLogger(PushCleanup.class);
    static final Duration RETENTION = Duration.ofDays(30);

    private final PushSettings settings;
    private final PushRepository repository;
    private final Clock clock;

    public PushCleanup(PushSettings settings, PushRepository repository, @Qualifier("pushClock") Clock clock) {
        this.settings = settings;
        this.repository = repository;
        this.clock = clock;
    }

    /** Run by {@link PushScheduling} on a push thread, not by {@code @Scheduled}. */
    public void scheduledPurge() {
        if (!settings.enabled()) return;
        try {
            purge();
        } catch (DataAccessException failure) {
            log.warn("Push cleanup failed: {}", failure.getClass().getSimpleName());
        }
    }

    int purge() {
        Instant before = clock.instant().minus(RETENTION);
        int deliveries = repository.purgeDeliveries(before);
        int events = repository.purgeEvents(before);
        int states = repository.purgeStates(before);
        log.info("PUSH_CLEANUP deliveries={} events={} states={}", deliveries, events, states);
        return deliveries + events + states;
    }
}
