package com.premierhub.fpl;

import com.premierhub.dbidle.MatchWindowSchedule;
import com.premierhub.dbidle.TestSchedules;
import com.premierhub.dbidle.TestSchedules.MutableClock;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;

class FplProvisionalSyncIdleGateTest {
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-30T02:30:00Z"));
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    private FplProvisionalSync sync(MatchWindowSchedule schedule) {
        return FplIdleTestFactory.provisional(jdbc, mock(TransactionTemplate.class), mock(FplSource.class), clock,
                schedule);
    }

    private int readsAt(FplProvisionalSync sync, String instant) {
        clock.set(Instant.parse(instant));
        int before = mockingDetails(jdbc).getInvocations().size();
        sync.runScheduledTick();
        return mockingDetails(jdbc).getInvocations().size() - before;
    }

    @Test
    void within72HoursOfAMatchItReadsOncePerHourlySlot() {
        FplProvisionalSync sync = sync(TestSchedules.withFixtures(clock,
                TestSchedules.finished(1, Instant.parse("2026-12-29T00:00:00Z")))); // 26.5 h ago
        assertEquals(0, readsAt(sync, "2026-12-30T02:30:00Z"));
        assertEquals(0, readsAt(sync, "2026-12-30T02:59:30Z"));
        assertEquals(1, readsAt(sync, "2026-12-30T03:00:00Z"));
        assertEquals(0, readsAt(sync, "2026-12-30T03:00:30Z"));
        assertEquals(0, readsAt(sync, "2026-12-30T03:02:30Z"));
        assertEquals(1, readsAt(sync, "2026-12-30T04:01:00Z"), "a slot missed at 04:00 is caught up within it");
    }

    @Test
    void withNoKickoffInThePast72HoursItNeverTouchesTheDatabase() {
        FplProvisionalSync sync = sync(TestSchedules.withFixtures(clock,
                TestSchedules.finished(1, Instant.parse("2026-12-26T12:00:00Z")),
                TestSchedules.scheduled(2, Instant.parse("2027-01-02T15:00:00Z"))));
        for (String instant : new String[] {"2026-12-30T03:00:00Z", "2026-12-30T04:00:00Z", "2026-12-30T05:01:00Z"}) {
            assertEquals(0, readsAt(sync, instant), instant);
        }
    }

    @Test
    void inAMatchWindowItKeepsTheTenMinuteCheck() {
        FplProvisionalSync sync = sync(TestSchedules.withFixtures(clock,
                TestSchedules.scheduled(1, Instant.parse("2026-12-30T15:00:00Z"))));
        assertEquals(1, readsAt(sync, "2026-12-30T15:30:00Z"));
        assertEquals(0, readsAt(sync, "2026-12-30T15:35:00Z"));
        assertEquals(1, readsAt(sync, "2026-12-30T15:40:00Z"));
    }

    @Test
    void withTheGateSwitchedOffItChecksEveryTenMinutesAsBefore() {
        FplProvisionalSync sync = sync(MatchWindowSchedule.alwaysOpen());
        assertEquals(1, readsAt(sync, "2026-12-30T02:30:00Z"));
        assertEquals(0, readsAt(sync, "2026-12-30T02:35:00Z"));
        assertEquals(1, readsAt(sync, "2026-12-30T02:40:00Z"));
    }
}
