package com.premierhub.push;

import com.premierhub.fpl.FplMappingReader.TeamMapping;
import com.premierhub.live.FplLiveClient;
import com.premierhub.live.LiveScoreService;
import com.premierhub.live.LiveStreamService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A cancelled goal must be confirmed by two different FPL fetches. Goes through the real LiveScoreService with
 * fake FPL JSON: the live job fetches every 30 s while the detector ticks every 15 s, so two ticks can read the
 * same fetch.
 */
class PushFetchConfirmationIntegrationTest extends PushIntegrationSupport {
    private static final int FPL_HOME = 101, FPL_AWAY = 102, SCORER_ELEMENT = 426;

    @Autowired ObjectMapper objectMapper;
    @Autowired PushSettings settings;
    @Autowired PushEvents events;
    @Autowired org.springframework.transaction.support.TransactionTemplate transactions;

    private final Deque<Optional<String>> fplAnswers = new ArrayDeque<>();
    private InterleavingLiveScores live;

    /** The real service; {@code interleave} runs once inside the next read, like a fetch landing mid-read. */
    static final class InterleavingLiveScores extends LiveScoreService {
        Runnable interleave;

        InterleavingLiveScores(org.springframework.jdbc.core.JdbcTemplate jdbc, FplLiveClient fpl, LiveStreamService stream,
                               ObjectMapper mapper, Clock clock, Map<Integer, TeamMapping> teams) {
            super(jdbc, fpl, stream, mapper, clock, teams, Map.of(SCORER_ELEMENT, new com.premierhub.fpl.FplMappingReader.PlayerMapping(SCORER_ELEMENT, 11, "Bruno Borges Fernandes", "Bruno Fernandes", "test", null)), true, "", List.of());
        }

        private void interleaveOnce() {
            Runnable hook = interleave;
            interleave = null;
            if (hook != null) hook.run();
        }

        @Override
        public List<com.premierhub.live.LiveMatchState> currentMatches() {
            interleaveOnce();
            return super.currentMatches();
        }

        @Override
        public List<FetchedMatch> currentMatchesWithFetchTime() {
            interleaveOnce();
            return super.currentMatchesWithFetchTime();
        }
    }
    private PushMatchSource source;

    @BeforeEach
    void realLiveScoreService() {
        follow(device("fan", server.endpoint("fan")), HOME);
        at(KICKOFF.plus(Duration.ofMinutes(1)));
        Clock shared = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return now(); }
        };
        FplLiveClient fpl = mock(FplLiveClient.class);
        when(fpl.fetchEventFixtures(anyInt())).thenAnswer(invocation -> fplAnswers.isEmpty()
                ? Optional.empty() : fplAnswers.poll());
        Map<Integer, TeamMapping> teams = Map.of(
                FPL_HOME, new TeamMapping(FPL_HOME, HOME, "Man Utd", "Manchester United FC"),
                FPL_AWAY, new TeamMapping(FPL_AWAY, AWAY, "Nott'm Forest", "Nottingham Forest FC"));
        live = new InterleavingLiveScores(jdbc, fpl, new LiveStreamService(20, 1_800_000L, false, 3_600_000L, shared),
                objectMapper, shared, teams);
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("liveScoreService", live);
        source = new PushMatchSource(jdbc, beans.getBeanProvider(LiveScoreService.class));
    }

    /** One FPL fetch (30 s cadence) answering the given score; every home goal is listed as Bruno Fernandes's. */
    private void fetch(int home, int away, int minute) {
        String scorers = home == 0 ? "" : "{\"element\":" + SCORER_ELEMENT + ",\"value\":" + home + "}";
        fplAnswers.add(Optional.of("[{\"team_h\":" + FPL_HOME + ",\"team_a\":" + FPL_AWAY + ",\"started\":true,"
                + "\"finished\":false,\"finished_provisional\":false,\"minutes\":" + minute + ",\"team_h_score\":" + home
                + ",\"team_a_score\":" + away + ",\"kickoff_time\":\"2026-12-26T12:00:00Z\",\"stats\":["
                + "{\"identifier\":\"goals_scored\",\"h\":[" + scorers + "],\"a\":[]}]}]"));
        assertTrue(live.pollOnce(), "fetch succeeded");
    }

    private void failedFetch() {
        fplAnswers.add(Optional.empty());
        assertEquals(false, live.pollOnce(), "fetch failed");
    }

    /** One detector tick (15 s cadence). */
    private int tick() {
        at(now().plusSeconds(15));
        return detector.process(source.snapshots(now()), now());
    }

    private void goalAtMinute24() {
        fetch(0, 0, 1);
        tick();
        at(now().plusSeconds(15));
        fetch(1, 0, 24);
        assertEquals(1, tick());
    }

    @Test
    void oneLowerFetchReadByManyTicksIsNotACancelledGoal() {
        goalAtMinute24();
        at(now().plusSeconds(15));
        fetch(0, 0, 26);
        for (int i = 0; i < 4; i++) assertEquals(0, tick(), "tick " + i + " reads the same fetch");
        assertEquals(List.of("GOAL"), eventTypes());
    }

    @Test
    void aFailedFetchAfterTheLowerOneDoesNotConfirm() {
        goalAtMinute24();
        at(now().plusSeconds(15));
        fetch(0, 0, 26);
        tick();
        at(now().plusSeconds(15));
        failedFetch();
        assertEquals(0, tick());
        assertEquals(0, tick());
        assertEquals(List.of("GOAL"), eventTypes());
    }

    @Test
    void twoFetchesAgreeingOnTheLowerScoreAnnounceOnce() {
        goalAtMinute24();
        at(now().plusSeconds(15));
        fetch(0, 0, 26);
        tick();
        tick();
        at(now().plusSeconds(15));
        fetch(0, 0, 26);
        assertEquals(1, tick());
        assertEquals(0, tick());
        at(now().plusSeconds(15));
        fetch(0, 0, 27);
        assertEquals(0, tick());
        assertEquals(List.of("GOAL", "GOAL_CANCELLED"), eventTypes());
    }

    @Test
    void lowerFetchFollowedByTheOldScoreAnnouncesNothing() {
        goalAtMinute24();
        at(now().plusSeconds(15));
        fetch(0, 0, 26);
        tick();
        at(now().plusSeconds(15));
        fetch(1, 0, 27);
        assertEquals(0, tick());
        tick();
        assertEquals(List.of("GOAL"), eventTypes());
    }

    @Test
    void anotherInstanceOrARestartReadingTheSameFetchDoesNotConfirm() {
        goalAtMinute24();
        at(now().plusSeconds(15));
        fetch(0, 0, 26);
        tick();
        PushEventDetector other = new PushEventDetector(settings, repository, events, source, ratings, transactions, clock);
        at(now().plusSeconds(1));
        assertEquals(0, other.process(source.snapshots(now()), now()), "the pending fetch time is in the database");
        at(now().plusSeconds(15));
        fetch(0, 0, 27);
        assertEquals(1, other.process(source.snapshots(now()), now()));
        assertEquals(List.of("GOAL", "GOAL_CANCELLED"), eventTypes());
    }

    @Test
    void aFetchLandingWhileTheMatchesAreReadIsNoCancelledGoal() {
        goalAtMinute24();
        at(now().plusSeconds(15));
        live.interleave = () -> fetch(0, 0, 26); // one lower fetch, landing in the middle of the detector's read
        tick();
        for (int i = 0; i < 3; i++) assertEquals(0, tick(), "tick " + i + " has no new fetch");
        assertEquals(List.of("GOAL"), eventTypes());
    }
}
