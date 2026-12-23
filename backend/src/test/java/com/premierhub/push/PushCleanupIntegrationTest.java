package com.premierhub.push;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PushCleanupIntegrationTest extends PushIntegrationSupport {
    @Autowired PushCleanup cleanup;

    @Test
    void purgesEventsAndDeliveriesOlderThanThirtyDays() {
        follow(device("fan", server.endpoint("fan")), HOME);
        at(KICKOFF.plus(Duration.ofMinutes(25)));
        detect(live(0, 0, 1));
        detect(live(1, 0, 24));
        sender.drain(Duration.ofSeconds(5));

        at(KICKOFF.plus(Duration.ofDays(30)));
        cleanup.purge();
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM push_events", Integer.class), "exactly 30 days: kept");

        at(KICKOFF.plus(Duration.ofDays(30)).plus(Duration.ofMinutes(26)));
        cleanup.purge();
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM push_events", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM push_deliveries", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM push_match_states", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM push_devices", Integer.class), "devices are kept");
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM push_club_follows", Integer.class), "follows are kept");
    }
}
