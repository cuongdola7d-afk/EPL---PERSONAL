package com.premierhub.dbidle;

import com.premierhub.dbidle.TestSchedules.MutableClock;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchWindowScheduleTest {
    private static final Instant KICKOFF = Instant.parse("2026-12-30T19:30:00Z");

    private static Instant at(Duration offset) { return KICKOFF.plus(offset); }

    private static Duration minutes(long m) { return Duration.ofMinutes(m); }

    @Test
    void windowOpensFortyMinutesBeforeKickoff() {
        MutableClock clock = new MutableClock(KICKOFF);
        MatchWindowSchedule gate = TestSchedules.withFixtures(clock, TestSchedules.scheduled(1, KICKOFF));
        assertFalse(gate.inMatchWindow(at(minutes(-41))), "41 minutes before kickoff: still idle");
        assertTrue(gate.inMatchWindow(at(minutes(-40))), "40 minutes before: open");
        assertTrue(gate.inMatchWindow(at(minutes(-39))), "39 minutes before: open (the kickoff push is at -30)");
        assertTrue(gate.inMatchWindow(KICKOFF));
    }

    @Test
    void finishedMatchClosesAtThreeHoursThirty() {
        MatchWindowSchedule gate = TestSchedules.withFixtures(new MutableClock(KICKOFF), TestSchedules.finished(1, KICKOFF));
        assertTrue(gate.inMatchWindow(at(minutes(210))));
        assertFalse(gate.inMatchWindow(at(minutes(211))));
    }

    @Test
    void unfinishedMatchStaysOpenUpToSixHoursThenStops() {
        MatchWindowSchedule gate = TestSchedules.withFixtures(new MutableClock(KICKOFF), TestSchedules.scheduled(1, KICKOFF));
        assertTrue(gate.inMatchWindow(at(minutes(211))), "long match, status not FINISHED yet: kept open");
        assertTrue(gate.inMatchWindow(at(minutes(360))));
        assertFalse(gate.inMatchWindow(at(minutes(361))), "stuck status: never keeps the database awake past 6 h");
        assertFalse(gate.inMatchWindow(at(Duration.ofDays(2))));
    }

    @Test
    void postponedCancelledAndSuspendedMatchesOpenNothing() {
        for (String status : new String[] {"POSTPONED", "CANCELLED", "SUSPENDED"}) {
            MatchWindowSchedule gate = TestSchedules.withFixtures(new MutableClock(KICKOFF),
                    new MatchWindowSchedule.Fixture(1, 18, KICKOFF, "TIMED", status));
            assertFalse(gate.inMatchWindow(KICKOFF), status);
            assertFalse(gate.inMatchWindow(at(minutes(-30))), status);
            assertFalse(gate.kickoffBetween(KICKOFF.minusSeconds(1), KICKOFF.plusSeconds(1)), status);
        }
    }

    @Test
    void matchesOneAfterAnotherKeepOneContinuousWindow() {
        Instant first = Instant.parse("2026-12-26T12:30:00Z");
        MatchWindowSchedule gate = TestSchedules.withFixtures(new MutableClock(first),
                TestSchedules.finished(1, first),
                TestSchedules.finished(2, first.plus(minutes(150))),   // 15:00
                TestSchedules.finished(3, first.plus(minutes(300))),   // 17:30
                TestSchedules.finished(4, first.plus(minutes(450))));  // 20:00
        for (Instant t = first.minus(minutes(40)); !t.isAfter(first.plus(minutes(450 + 210))); t = t.plusSeconds(60)) {
            assertTrue(gate.inMatchWindow(t), "open all day long: " + t);
        }
        assertFalse(gate.inMatchWindow(first.plus(minutes(450 + 211))));
    }

    @Test
    void windowCrossesMidnightUtc() {
        Instant late = Instant.parse("2026-12-31T23:30:00Z");
        MatchWindowSchedule gate = TestSchedules.withFixtures(new MutableClock(late), TestSchedules.finished(1, late));
        assertTrue(gate.inMatchWindow(Instant.parse("2026-12-31T22:50:00Z")));
        assertTrue(gate.inMatchWindow(Instant.parse("2027-01-01T00:30:00Z")));
        assertTrue(gate.inMatchWindow(Instant.parse("2027-01-01T03:00:00Z")));
        assertFalse(gate.inMatchWindow(Instant.parse("2027-01-01T03:01:00Z")));
    }

    @Test
    void hourlySlotIsMinutesZeroToTwoUtc() {
        MatchWindowSchedule gate = TestSchedules.withFixtures(new MutableClock(KICKOFF));
        assertTrue(gate.inHourlySlot(Instant.parse("2026-12-29T02:00:00Z")));
        assertTrue(gate.inHourlySlot(Instant.parse("2026-12-29T02:02:59Z")));
        assertFalse(gate.inHourlySlot(Instant.parse("2026-12-29T02:03:00Z")));
        assertFalse(gate.inHourlySlot(Instant.parse("2026-12-29T02:59:59Z")));
        assertTrue(gate.inHourlySlot(Instant.parse("2026-12-29T00:01:00Z")));
        assertEquals(MatchWindowSchedule.slotOf(Instant.parse("2026-12-29T02:00:00Z")),
                MatchWindowSchedule.slotOf(Instant.parse("2026-12-29T02:59:59Z")));
    }

    @Test
    void gateQuestionsNeverTouchTheDatabase() {
        IdleTestDatabase db = new IdleTestDatabase();
        db.fixture(1, KICKOFF, "TIMED");
        MatchWindowSchedule gate = new MatchWindowSchedule(db.jdbc, new MutableClock(KICKOFF), true);
        gate.afterSingletonsInstantiated();
        int before = db.dataSource.touches();
        for (int i = 0; i < 1000; i++) {
            gate.inMatchWindow(KICKOFF.plusSeconds(i));
            gate.inHourlySlot(KICKOFF.plusSeconds(i));
            gate.kickoffBetween(KICKOFF.minusSeconds(i), KICKOFF);
            gate.fixtures();
        }
        assertEquals(before, db.dataSource.touches());
    }

    @Test
    void newKickoffTimeAfterASyncMovesTheWindow() {
        IdleTestDatabase db = new IdleTestDatabase();
        db.fixture(1, KICKOFF, "TIMED");
        MutableClock clock = new MutableClock(KICKOFF.minus(Duration.ofDays(1)));
        MatchWindowSchedule gate = new MatchWindowSchedule(db.jdbc, clock, true);
        gate.afterSingletonsInstantiated();
        assertTrue(gate.inMatchWindow(KICKOFF));

        Instant moved = KICKOFF.plus(Duration.ofDays(1));
        db.jdbc.update("UPDATE football_data_fixtures SET kickoff_utc = ? WHERE fixture_id = 1", moved.toString());
        gate.onFixturesSynced(new FixturesSyncedEvent(1));

        assertFalse(gate.inMatchWindow(KICKOFF), "the old time no longer opens the window");
        assertTrue(gate.inMatchWindow(moved.minus(minutes(39))));
    }

    @Test
    void failedReloadKeepsThePreviousCopy() {
        IdleTestDatabase db = new IdleTestDatabase();
        db.fixture(1, KICKOFF, "TIMED");
        MatchWindowSchedule gate = new MatchWindowSchedule(db.jdbc, new MutableClock(KICKOFF), true);
        gate.afterSingletonsInstantiated();
        db.dataSource.failing(true);
        assertFalse(gate.reload());
        assertEquals(1, gate.fixtures().size());
        assertTrue(gate.inMatchWindow(KICKOFF));
        assertFalse(gate.inMatchWindow(KICKOFF.plus(Duration.ofDays(1))));
    }

    @Test
    void neverLoadedKeepsTheGateOpenAndRetriesWithGrowingPauses() {
        IdleTestDatabase db = new IdleTestDatabase();
        db.fixture(1, KICKOFF, "TIMED");
        Instant start = Instant.parse("2026-12-29T02:10:00Z");
        MutableClock clock = new MutableClock(start);
        MatchWindowSchedule gate = new MatchWindowSchedule(db.jdbc, clock, true);
        db.dataSource.failing(true);
        gate.afterSingletonsInstantiated(); // database down at startup
        assertFalse(gate.loaded());
        assertTrue(gate.inMatchWindow(start), "unknown schedule is never taken as 'no matches'");

        // Retries after 30 s, 60 s, 120 s ... (at most 10 min), not on every tick.
        int attempts = db.dataSource.connections();
        for (int second = 1; second <= 300; second++) {
            clock.set(start.plusSeconds(second));
            gate.maintain();
        }
        int retries = db.dataSource.connections() - attempts;
        assertEquals(3, retries, "retries at +30 s, +90 s, +210 s");

        db.dataSource.failing(false);
        clock.set(start.plusSeconds(300 + 240));
        gate.maintain();
        assertTrue(gate.loaded());
        assertFalse(gate.inMatchWindow(clock.instant()), "loaded: the real schedule decides");
    }

    @Test
    void maintainReloadsOncePerSlotOutsideMatchesAndEveryTenMinutesInAWindow() {
        IdleTestDatabase db = new IdleTestDatabase();
        db.fixture(1, KICKOFF, "TIMED");
        Instant start = Instant.parse("2026-12-29T01:30:00Z");
        MutableClock clock = new MutableClock(start);
        MatchWindowSchedule gate = new MatchWindowSchedule(db.jdbc, clock, true);
        gate.afterSingletonsInstantiated();

        int before = db.dataSource.connections();
        for (int second = 30; second <= 3600; second += 30) { // 01:30 -> 02:30, ticks every 30 s
            clock.set(start.plusSeconds(second));
            gate.maintain();
        }
        assertEquals(1, db.dataSource.connections() - before, "one reload in the 02:00 slot");

        clock.set(KICKOFF.minus(minutes(30)));
        gate.maintain(); // in the window: reload (last one older than 10 minutes)
        before = db.dataSource.connections();
        for (int second = 30; second <= 1800; second += 30) {
            clock.set(KICKOFF.minus(minutes(30)).plusSeconds(second));
            gate.maintain();
        }
        assertEquals(3, db.dataSource.connections() - before, "every 10 minutes during match hours");
    }

    @Test
    void switchedOffTheGateIsAlwaysOpenAndLoadsNothing() {
        IdleTestDatabase db = new IdleTestDatabase();
        MatchWindowSchedule gate = new MatchWindowSchedule(db.jdbc, new MutableClock(KICKOFF), false);
        int before = db.dataSource.touches();
        gate.afterSingletonsInstantiated();
        gate.maintain();
        assertEquals(before, db.dataSource.touches());
        assertTrue(gate.inMatchWindow(KICKOFF.plus(Duration.ofDays(100))));
        assertTrue(gate.inHourlySlot(Instant.parse("2026-12-29T02:30:00Z")));
        assertTrue(MatchWindowSchedule.alwaysOpen().inMatchWindow(Instant.EPOCH));
    }
}
