package com.premierhub.sync;

import com.premierhub.dbidle.MatchWindowSchedule;
import com.premierhub.dbidle.TestSchedules;
import com.premierhub.dbidle.TestSchedules.MutableClock;
import com.premierhub.sync.FootballDataAutoSync.TickOutcome;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FootballDataAutoSyncIdleGateTest {
    private static final Instant KICKOFF = Instant.parse("2026-12-30T15:00:00Z");

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-30T02:30:00Z"));
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final FootballDataSync sync = mock(FootballDataSync.class);

    private FootballDataAutoSync autoSync(MatchWindowSchedule schedule) throws Exception {
        when(sync.sync()).thenReturn(new FootballDataSync.Result(0, 0, 20, 380, 20));
        return SyncIdleTestFactory.autoSync(sync, jdbc, schedule, clock);
    }

    private TickOutcome at(FootballDataAutoSync autoSync, String instant) {
        clock.set(Instant.parse(instant));
        return autoSync.runIfDue();
    }

    @Test
    void theFirstRunIsImmediateThenTheSixHourSyncWaitsForTheHourlySlot() throws Exception {
        FootballDataAutoSync autoSync = autoSync(TestSchedules.withFixtures(clock, TestSchedules.scheduled(1, KICKOFF)));
        assertEquals(TickOutcome.SYNCED, autoSync.runIfDue(), "02:30, right after startup, outside the slot");
        assertEquals(TickOutcome.NOT_DUE, at(autoSync, "2026-12-30T08:30:00Z"), "6 h passed, but 08:30 is not the slot");
        assertEquals(TickOutcome.NOT_DUE, at(autoSync, "2026-12-30T08:59:59Z"));
        assertEquals(TickOutcome.SYNCED, at(autoSync, "2026-12-30T09:00:00Z"));
        verifyNoInteractions(jdbc); // the matchday check reads the schedule in memory
    }

    @Test
    void duringMatchHoursItKeepsTheTenMinutePace() throws Exception {
        FootballDataAutoSync autoSync = autoSync(TestSchedules.withFixtures(clock, TestSchedules.scheduled(1, KICKOFF)));
        assertEquals(TickOutcome.SYNCED, at(autoSync, "2026-12-30T14:50:00Z"));
        assertEquals(TickOutcome.NOT_DUE, at(autoSync, "2026-12-30T14:55:00Z"));
        assertEquals(TickOutcome.SYNCED, at(autoSync, "2026-12-30T15:00:00Z"));
        assertEquals(TickOutcome.SYNCED, at(autoSync, "2026-12-30T16:10:00Z"));
        assertTrue(autoSync.isMatchdayWindow(Instant.parse("2026-12-30T16:10:00Z")));
        verifyNoInteractions(jdbc);
    }

    @Test
    void withTheGateSwitchedOffTheSixHourSyncRunsAtAnyMinute() throws Exception {
        FootballDataAutoSync autoSync = autoSync(MatchWindowSchedule.alwaysOpen());
        assertEquals(TickOutcome.SYNCED, autoSync.runIfDue());
        assertEquals(TickOutcome.SYNCED, at(autoSync, "2026-12-30T08:30:00Z"));
    }
}
