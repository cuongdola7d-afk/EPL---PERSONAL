package com.premierhub.dbidle;

import com.premierhub.dbidle.TestSchedules.MutableClock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DbIdleHealthIndicatorTest {
    /** 02:30 UTC: outside the hourly slot, no match. */
    private static final Instant QUIET = Instant.parse("2026-12-29T02:30:00Z");

    private static MatchWindowSchedule noMatches(MutableClock clock) {
        return TestSchedules.withFixtures(clock);
    }

    @Test
    void databaseDownAtStartupIsDownUntilItAnswers() {
        IdleTestDatabase db = new IdleTestDatabase();
        MutableClock clock = new MutableClock(QUIET);
        DbIdleHealthIndicator health = new DbIdleHealthIndicator(db.dataSource, noMatches(clock));
        db.dataSource.failing(true);
        assertEquals(Status.DOWN, health.health().getStatus(), "wrong database configuration fails the deploy");
        assertEquals(Status.DOWN, health.health().getStatus());
        db.dataSource.failing(false);
        assertEquals(Status.UP, health.health().getStatus());
    }

    @Test
    void afterTheFirstSuccessCallsDoNotTouchTheDatabaseOutsideTheSlot() {
        IdleTestDatabase db = new IdleTestDatabase();
        MutableClock clock = new MutableClock(QUIET);
        DbIdleHealthIndicator health = new DbIdleHealthIndicator(db.dataSource, noMatches(clock));
        assertEquals(Status.UP, health.health().getStatus());
        int after = db.dataSource.touches();
        for (int i = 0; i < 200; i++) { // every 30 s for 100 minutes, but only 02:30..02:59 and 03:03.. are quiet
            clock.set(QUIET.plusSeconds(i * 9L)); // 02:30 -> 02:59:51
            assertEquals(Status.UP, health.health().getStatus());
        }
        assertEquals(after, db.dataSource.touches());
    }

    @Test
    void inTheSlotItRechecksAtMostOncePerMinuteAndAFailedRecheckStaysUp() {
        IdleTestDatabase db = new IdleTestDatabase();
        MutableClock clock = new MutableClock(QUIET);
        DbIdleHealthIndicator health = new DbIdleHealthIndicator(db.dataSource, noMatches(clock));
        int before = db.dataSource.connections();
        health.health();
        int perCheck = db.dataSource.connections() - before; // Boot's check: product name + validation query
        assertTrue(perCheck > 0);
        before = db.dataSource.connections();
        Instant slot = Instant.parse("2026-12-29T03:00:00Z");
        for (int second = 0; second < 180; second += 10) {
            clock.set(slot.plusSeconds(second));
            health.health();
        }
        assertEquals(3 * perCheck, db.dataSource.connections() - before, "03:00, 03:01, 03:02");

        db.dataSource.failing(true);
        clock.set(Instant.parse("2026-12-29T04:00:00Z"));
        assertEquals(Status.UP, health.health().getStatus(), "a flickering database must not restart the server");
        assertTrue(db.dataSource.connections() - before > 3 * perCheck, "the recheck did try");
    }

    @Test
    void switchedOffEveryCallChecksTheDatabaseAsBefore() {
        IdleTestDatabase db = new IdleTestDatabase();
        DbIdleHealthIndicator health = new DbIdleHealthIndicator(db.dataSource,
                new MatchWindowSchedule(db.jdbc, new MutableClock(QUIET), false));
        int before = db.dataSource.connections();
        health.health();
        int perCheck = db.dataSource.connections() - before;
        assertTrue(perCheck > 0);
        before = db.dataSource.connections();
        for (int i = 0; i < 5; i++) health.health();
        assertEquals(5 * perCheck, db.dataSource.connections() - before);
        db.dataSource.failing(true);
        assertEquals(Status.DOWN, health.health().getStatus());
    }
}
