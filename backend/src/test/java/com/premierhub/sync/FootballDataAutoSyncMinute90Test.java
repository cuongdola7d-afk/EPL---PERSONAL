package com.premierhub.sync;

import com.premierhub.dbidle.MatchWindowSchedule;
import com.premierhub.dbidle.TestSchedules;
import com.premierhub.dbidle.TestSchedules.MutableClock;
import com.premierhub.live.LiveMatchState;
import com.premierhub.sync.FootballDataAutoSync.TickOutcome;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** football-data every 3 minutes while a live match in memory is at minute 90 or later. */
class FootballDataAutoSyncMinute90Test {
    private static final Instant KICKOFF = Instant.parse("2026-12-30T15:00:00Z");

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-30T16:30:00Z"));
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final FootballDataSync sync = mock(FootballDataSync.class);
    private final List<LiveMatchState> live = new CopyOnWriteArrayList<>();

    private FootballDataAutoSync autoSync(MatchWindowSchedule schedule) throws Exception {
        when(sync.sync()).thenReturn(new FootballDataSync.Result(0, 0, 20, 380, 20));
        return SyncIdleTestFactory.autoSync(sync, jdbc, schedule, clock, () -> List.copyOf(live));
    }

    private FootballDataAutoSync matchdaySync() throws Exception {
        return autoSync(TestSchedules.withFixtures(clock, TestSchedules.scheduled(1, KICKOFF),
                TestSchedules.scheduled(2, KICKOFF)));
    }

    private TickOutcome at(FootballDataAutoSync autoSync, String instant) {
        clock.set(Instant.parse(instant));
        return autoSync.runIfDue();
    }

    private static LiveMatchState state(int fixtureId, String status, int minute) {
        return new LiveMatchState(fixtureId, status, minute, 1, 0, List.of(), List.of(), List.of(),
                Instant.parse("2026-12-30T16:40:00Z"), LiveMatchState.SOURCE_FPL, false);
    }

    @Test
    void aMatchAtMinute90SyncsEveryThreeMinutesThenBackToTen() throws Exception {
        FootballDataAutoSync autoSync = matchdaySync();
        assertEquals(TickOutcome.SYNCED, at(autoSync, "2026-12-30T16:40:00Z"));
        live.add(state(1, LiveMatchState.STATUS_LIVE, 89));
        assertEquals(TickOutcome.NOT_DUE, at(autoSync, "2026-12-30T16:43:00Z"), "minute 89: still 10 minutes");
        live.set(0, state(1, LiveMatchState.STATUS_LIVE, 90));
        assertEquals(TickOutcome.SYNCED, at(autoSync, "2026-12-30T16:44:00Z"));
        assertEquals(TickOutcome.NOT_DUE, at(autoSync, "2026-12-30T16:46:59Z"));
        assertEquals(TickOutcome.SYNCED, at(autoSync, "2026-12-30T16:47:00Z"));
        assertEquals(Duration.ofMinutes(3), autoSync.currentInterval(clock.instant()));

        live.set(0, state(1, LiveMatchState.STATUS_FT, 90)); // full time: back to 10 minutes
        assertEquals(TickOutcome.NOT_DUE, at(autoSync, "2026-12-30T16:50:00Z"));
        assertEquals(TickOutcome.NOT_DUE, at(autoSync, "2026-12-30T16:56:59Z"));
        assertEquals(TickOutcome.SYNCED, at(autoSync, "2026-12-30T16:57:00Z"));
        assertEquals(Duration.ofMinutes(10), autoSync.currentInterval(clock.instant()));
        verifyNoInteractions(jdbc); // the pace reads only memory
    }

    @Test
    void severalMatchesAtMinute90KeepTheSameThreeMinutePace() throws Exception {
        FootballDataAutoSync autoSync = matchdaySync();
        live.add(state(1, LiveMatchState.STATUS_LIVE, 90));
        live.add(state(2, LiveMatchState.STATUS_LIVE, 94));
        assertEquals(TickOutcome.SYNCED, at(autoSync, "2026-12-30T16:45:00Z"));
        assertEquals(TickOutcome.NOT_DUE, at(autoSync, "2026-12-30T16:47:00Z"));
        assertEquals(TickOutcome.SYNCED, at(autoSync, "2026-12-30T16:48:00Z"));
    }

    @Test
    void aMatchStuckAtMinute90ForMoreThanAnHourFallsBackToTenMinutes() throws Exception {
        FootballDataAutoSync autoSync = matchdaySync();
        live.add(state(1, LiveMatchState.STATUS_LIVE, 90));
        assertEquals(TickOutcome.SYNCED, at(autoSync, "2026-12-30T16:45:00Z")); // first seen at 90 now
        assertEquals(TickOutcome.SYNCED, at(autoSync, "2026-12-30T17:42:00Z"));
        assertEquals(TickOutcome.SYNCED, at(autoSync, "2026-12-30T17:45:00Z"), "exactly 60 minutes: still fresh");
        assertEquals(TickOutcome.NOT_DUE, at(autoSync, "2026-12-30T17:48:00Z"), "over 60 minutes: 10-minute pace");
        assertEquals(TickOutcome.SYNCED, at(autoSync, "2026-12-30T17:55:00Z"));
    }

    @Test
    void errorsKeepTheirBackoffEvenAtMinute90() throws Exception {
        FootballDataAutoSync autoSync = matchdaySync();
        live.add(state(1, LiveMatchState.STATUS_LIVE, 90));
        when(sync.sync()).thenThrow(new IOException("HTTP 429"));
        assertEquals(TickOutcome.FAILED, at(autoSync, "2026-12-30T16:45:00Z"));
        assertEquals(TickOutcome.NOT_DUE, at(autoSync, "2026-12-30T16:48:00Z"), "backoff 10 minutes, not 3");
        assertEquals(TickOutcome.NOT_DUE, at(autoSync, "2026-12-30T16:54:59Z"));
        assertEquals(Duration.ofMinutes(10), autoSync.currentInterval(clock.instant()));
        assertEquals(TickOutcome.FAILED, at(autoSync, "2026-12-30T16:55:00Z"));
        assertEquals(Duration.ofMinutes(20), autoSync.currentInterval(clock.instant()));
    }

    @Test
    void outsideMatchHoursAStaleLiveStateDoesNotWakeTheDatabase() throws Exception {
        // No match today: the gate closes outside minutes 00-02, whatever the live memory says.
        FootballDataAutoSync autoSync = autoSync(TestSchedules.withFixtures(clock,
                TestSchedules.scheduled(1, Instant.parse("2027-01-05T15:00:00Z"))));
        live.add(state(1, LiveMatchState.STATUS_LIVE, 90));
        assertEquals(TickOutcome.SYNCED, at(autoSync, "2026-12-30T02:30:00Z"), "first run after startup");
        assertEquals(TickOutcome.NOT_DUE, at(autoSync, "2026-12-30T02:33:00Z"));
        assertEquals(TickOutcome.NOT_DUE, at(autoSync, "2026-12-30T02:59:00Z"));
    }

    @Test
    void aThreeMinutePaceStaysUnderTenRequestsPerMinute() throws Exception {
        FootballDataAutoSync autoSync = matchdaySync();
        live.add(state(1, LiveMatchState.STATUS_LIVE, 90));
        List<Instant> syncs = new ArrayList<>();
        Instant start = Instant.parse("2026-12-30T16:40:00Z");
        for (int second = 0; second <= 30 * 60; second += 15) { // a tick every 15 seconds for half an hour
            clock.set(start.plusSeconds(second));
            if (autoSync.runIfDue() == TickOutcome.SYNCED) syncs.add(clock.instant());
        }
        assertEquals(11, syncs.size(), "16:40, then every 3 minutes until 17:10");
        for (int i = 1; i < syncs.size(); i++) {
            assertTrue(!syncs.get(i).isBefore(syncs.get(i - 1).plus(Duration.ofMinutes(3))));
        }
        // football-data allows 10 requests per minute; each sync makes REQUESTS_PER_SYNC (3) requests.
        int maxInAMinute = 0;
        for (Instant from : syncs) {
            long inWindow = syncs.stream().filter(t -> !t.isBefore(from) && t.isBefore(from.plusSeconds(60))).count();
            maxInAMinute = Math.max(maxInAMinute, (int) inWindow * FootballDataAutoSync.REQUESTS_PER_SYNC);
        }
        assertEquals(3, maxInAMinute);
    }
}
