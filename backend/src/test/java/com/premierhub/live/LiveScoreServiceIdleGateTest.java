package com.premierhub.live;

import com.premierhub.dbidle.MatchWindowSchedule;
import com.premierhub.dbidle.TestSchedules;
import com.premierhub.dbidle.TestSchedules.MutableClock;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verifyNoInteractions;

/** Live polling reads the season's fixtures only in a match window (or while a match it tracks is still live). */
class LiveScoreServiceIdleGateTest {
    private static final Instant KICKOFF = Instant.parse("2026-12-30T15:00:00Z");

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-30T03:01:00Z"));
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final FplLiveClient fpl = mock(FplLiveClient.class);

    private LiveScoreService service(MatchWindowSchedule schedule) {
        return new LiveScoreService(jdbc, fpl, mock(LiveStreamService.class), new ObjectMapper(), clock, Map.of(),
                Map.of(), true, "", List.of(), schedule);
    }

    @Test
    void outsideMatchHoursAPollTouchesNeitherTheDatabaseNorFpl() {
        LiveScoreService live = service(TestSchedules.withFixtures(clock, TestSchedules.scheduled(1, KICKOFF)));
        for (String at : new String[] {"2026-12-30T03:01:00Z", "2026-12-30T10:00:00Z", "2026-12-30T14:19:30Z"}) {
            clock.set(Instant.parse(at));
            assertFalse(live.pollOnce());
        }
        verifyNoInteractions(jdbc, fpl);
    }

    @Test
    void startedDuringAMatchItReadsTheFixturesOnTheFirstPoll() {
        LiveScoreService live = service(TestSchedules.withFixtures(clock, TestSchedules.scheduled(1, KICKOFF)));
        clock.set(KICKOFF.plusSeconds(55 * 60));
        live.pollOnce();
        assertTrue(mockingDetails(jdbc).getInvocations().size() > 0, "the fixtures were read at once");
    }

    @Test
    void withTheGateSwitchedOffEveryPollReadsTheFixturesAsBefore() {
        LiveScoreService live = service(MatchWindowSchedule.alwaysOpen());
        live.pollOnce();
        assertTrue(mockingDetails(jdbc).getInvocations().size() > 0);
    }
}
