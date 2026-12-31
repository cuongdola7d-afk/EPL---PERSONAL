package com.premierhub.push;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class PushDetectionIntegrationTest extends PushIntegrationSupport {
    @Autowired PushSettings settings;
    @Autowired PushEvents events;
    @Autowired PushMatchSource source;
    @Autowired TransactionTemplate transactions;
    @Autowired PlatformTransactionManager transactionManager;

    @BeforeEach
    void oneFollower() {
        follow(device("fan", server.endpoint("fan")), HOME);
        at(KICKOFF.plus(Duration.ofMinutes(1)));
    }

    private Map<String, Object> lastEvent() {
        return jdbc.queryForMap("SELECT * FROM push_events ORDER BY id DESC LIMIT 1");
    }

    @Test
    void scoreIncreaseIsAnnouncedWithTheNewScore() {
        assertEquals(0, detect(live(0, 0, 1)), "first read is a baseline");
        at(KICKOFF.plus(Duration.ofMinutes(25)));
        assertEquals(1, detect(live(1, 0, 24)));
        Map<String, Object> event = lastEvent();
        assertEquals("GOAL", event.get("type"));
        assertEquals("Bàn thắng! Bruno Fernandes ghi bàn", event.get("title"));
        assertEquals("Man Utd 1 \u2013 0 Nottingham Forest \u00b7 24\u2019", event.get("body"));
        assertEquals("/#matches/700?season=2026", event.get("url"));
        assertEquals("match-700", event.get("tag"));
        assertEquals(1, event.get("recipients"));
        assertEquals(now().plus(Duration.ofMinutes(10)), ((java.sql.Timestamp) event.get("deadline_at")).toInstant());
    }

    @Test
    void scoreDecreaseNeedsTwoAgreeingReads() {
        detect(live(0, 0, 1));
        detect(live(1, 0, 24));
        assertEquals(0, detect(live(0, 0, 26)), "one lower read is not enough");
        assertEquals(1, detect(live(0, 0, 26)));
        Map<String, Object> event = lastEvent();
        assertEquals("GOAL_CANCELLED", event.get("type"));
        assertEquals("Bàn thắng bị hủy", event.get("title"));
        assertEquals("Man Utd 0 \u2013 0 Nottingham Forest \u00b7 26\u2019", event.get("body"));
    }

    @Test
    void aSingleLowerReadThatRecoversIsIgnored() {
        detect(live(0, 0, 1));
        detect(live(1, 0, 24));
        detect(live(0, 0, 25));
        assertEquals(0, detect(live(1, 0, 26)), "back to the stored score: no event");
        assertEquals(0, detect(live(0, 0, 27)), "pending was cleared, so this is again only the first lower read");
        assertEquals(List.of("GOAL"), eventTypes());
    }

    @Test
    void goalCancelledThenScoredAgainIsAnnouncedAgain() {
        detect(live(0, 0, 1));
        detect(live(1, 0, 24));
        detect(live(0, 0, 26));
        detect(live(0, 0, 26));
        assertEquals(1, detect(live(1, 0, 31)));
        assertEquals(List.of("GOAL", "GOAL_CANCELLED", "GOAL"), eventTypes());
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(DISTINCT dedupe_key) FROM push_events", Integer.class));
    }

    @Test
    void twoGoalJumpIsOneNotificationWithTheNewScore() {
        detect(live(0, 0, 1));
        assertEquals(1, detect(live(2, 0, 40)));
        assertEquals("Bàn thắng! Bruno Fernandes ghi bàn", lastEvent().get("title"), "one scorer twice: the name once");
        assertEquals("Man Utd 2 \u2013 0 Nottingham Forest \u00b7 40\u2019", lastEvent().get("body"));
        assertEquals(1, deliveries("GOAL"));
    }

    @Test
    void nullOrMissingScoresAreIgnored() {
        detect(live(1, 0, 10));
        assertEquals(0, detect(live(null, null, 11)));
        assertEquals(0, detect(live(null, 0, 12)));
        assertEquals(0, detect(live(1, 0, 13)));
        assertEquals(0, detect(live(0, 0, 14)), "first lower read");
        assertEquals(0, detect(live(null, null, 15)), "null does not confirm nor clear");
        assertEquals(1, detect(live(0, 0, 16)), "second agreeing read");
        assertEquals(List.of("GOAL_CANCELLED"), eventTypes());
    }

    @Test
    void serverStartedMidMatchOnlyRecordsABaseline() {
        at(KICKOFF.plus(Duration.ofMinutes(60)));
        assertEquals(0, detect(live(2, 1, 58)));
        assertEquals(0, detect(live(2, 1, 59)));
        assertEquals(1, detect(live(3, 1, 61)));
        assertEquals("Bàn thắng! Bruno Fernandes ghi bàn", lastEvent().get("title"));
        assertEquals("Man Utd 3 \u2013 1 Nottingham Forest \u00b7 61\u2019", lastEvent().get("body"));
    }

    @Test
    void standingAtMinute45ThroughTheBreakCreatesNoEvent() {
        detect(live(1, 0, 40));
        for (int minutesAfterKickoff = 46; minutesAfterKickoff <= 62; minutesAfterKickoff += 2) {
            at(KICKOFF.plus(Duration.ofMinutes(minutesAfterKickoff)));
            assertEquals(0, detect(live(1, 0, 45)), "halftime is not a push event");
        }
        at(KICKOFF.plus(Duration.ofMinutes(64)));
        assertEquals(0, detect(live(1, 0, 46)), "second half kick-off is not a push event");
        assertEquals(List.of(), eventTypes());
    }

    @Test
    void restartDoesNotRepeatEvents() {
        detect(live(0, 0, 1));
        detect(live(1, 0, 24));
        PushEventDetector restarted = new PushEventDetector(settings, repository, events, source, ratings, transactions, clock);
        assertEquals(0, restarted.process(List.of(live(1, 0, 25)), now()));
        assertEquals(0, restarted.process(List.of(live(1, 0, 25)), now()));
        assertEquals(List.of("GOAL"), eventTypes());
    }

    @Test
    void twoInstancesInParallelCreateEachEventOnce() throws Exception {
        PushEventDetector second = new PushEventDetector(settings, repository, events, source, ratings, transactions, clock);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<MatchSnapshot> reads = List.of(live(0, 0, 1), live(1, 0, 10), live(2, 0, 20), live(2, 1, 30),
                    live(3, 1, 40));
            for (MatchSnapshot read : reads) {
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Integer>> results = new ArrayList<>();
                for (PushEventDetector instance : List.of(detector, second)) {
                    results.add(pool.submit(() -> { start.await(); return instance.process(List.of(read), now()); }));
                }
                start.countDown();
                int created = 0;
                for (Future<Integer> result : results) created += result.get();
                assertTrue(created <= 1, "at most one instance creates the event");
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(List.of("GOAL", "GOAL", "GOAL", "GOAL"), eventTypes());
        assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM push_deliveries", Integer.class));
        assertEquals(5, jdbc.queryForObject("SELECT seq FROM push_match_states WHERE fixture_id = ?", Long.class, MATCH));
    }

    @Test
    void kickoffIsSentOnceInTheLastThirtyMinutes() {
        at(KICKOFF.minus(Duration.ofMinutes(31)));
        assertEquals(0, detect(scheduled(KICKOFF, "SCHEDULED")));
        at(KICKOFF.minus(Duration.ofMinutes(30)));
        assertEquals(1, detect(scheduled(KICKOFF, "SCHEDULED")));
        Map<String, Object> event = lastEvent();
        assertEquals("Man Utd \u2013 Nottingham Forest", event.get("title"));
        assertEquals("30 phút nữa", event.get("body"));
        assertEquals(KICKOFF, ((java.sql.Timestamp) event.get("deadline_at")).toInstant());
        at(KICKOFF.minus(Duration.ofMinutes(10)));
        assertEquals(0, detect(scheduled(KICKOFF, "SCHEDULED")));
        at(KICKOFF);
        assertEquals(0, detect(scheduled(KICKOFF, "SCHEDULED")), "never at or after kickoff");
    }

    @Test
    void kickoffFollowsATimeChange() {
        at(KICKOFF.minus(Duration.ofMinutes(25)));
        assertEquals(1, detect(scheduled(KICKOFF, "SCHEDULED")));
        Instant moved = KICKOFF.plus(Duration.ofHours(2));
        assertEquals(0, detect(scheduled(moved, "SCHEDULED")), "new time is not close yet");
        at(moved.minus(Duration.ofMinutes(20)));
        assertEquals(1, detect(scheduled(moved, "SCHEDULED")));
        assertEquals("20 phút nữa", lastEvent().get("body"));
        assertEquals(0, detect(scheduled(moved, "SCHEDULED")));
        assertEquals(List.of("KICKOFF", "KICKOFF"), eventTypes());
    }

    @Test
    void postponedMatchesGetNothing() {
        at(KICKOFF.minus(Duration.ofMinutes(20)));
        assertEquals(0, detect(scheduled(KICKOFF, "POSTPONED")));
        assertEquals(0, detect(scheduled(KICKOFF, "CANCELLED")));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM push_match_states", Integer.class));
        assertTrue(eventTypes().isEmpty());
    }

    @Test
    void fullTimeWaitsForTheRatingTab() {
        detect(live(0, 0, 1));
        detect(live(1, 0, 24));
        Instant whistle = KICKOFF.plus(Duration.ofMinutes(110));
        at(whistle);
        assertEquals(0, detect(fullTime(1, 0)), "tab not open yet");
        at(whistle.plus(Duration.ofMinutes(5)));
        when(ratings.open(MATCH)).thenReturn(true);
        assertEquals(1, detect(fullTime(1, 0)));
        Map<String, Object> event = lastEvent();
        assertEquals("FULL_TIME", event.get("type"));
        assertEquals("Hết trận: Man Utd 1 \u2013 0 Nottingham Forest", event.get("title"));
        assertEquals("Bạn chấm mấy điểm?", event.get("body"));
        assertEquals("/#matches/700?season=2026&tab=fan", event.get("url"));
        assertEquals(whistle.plus(Duration.ofHours(3)), ((java.sql.Timestamp) event.get("deadline_at")).toInstant());
        assertEquals(0, detect(fullTime(1, 0)), "sent once");
    }

    @Test
    void fullTimeWithoutAnOpenTabAfterFifteenMinutesSaysWatchAgain() {
        detect(live(2, 2, 80));
        Instant whistle = KICKOFF.plus(Duration.ofMinutes(110));
        at(whistle);
        detect(fullTime(2, 2));
        at(whistle.plus(Duration.ofMinutes(14)).plusSeconds(59));
        assertEquals(0, detect(fullTime(2, 2)));
        at(whistle.plus(Duration.ofMinutes(15)));
        assertEquals(1, detect(fullTime(2, 2)));
        assertEquals("Xem lại trận đấu", lastEvent().get("body"));
        assertEquals("/#matches/700?season=2026", lastEvent().get("url"));
    }

    @Test
    void finishedAtFirstSightingAnnouncesNothing() {
        at(KICKOFF.plus(Duration.ofHours(2)));
        when(ratings.open(MATCH)).thenReturn(true);
        assertEquals(0, detect(fullTime(3, 0)));
        assertEquals(0, detect(fullTime(3, 0)));
        assertTrue(eventTypes().isEmpty());
    }

    @Test
    void fullTimeUsesTheScoreOfTheFinalReadEvenWhenItIsLower() {
        detect(live(0, 0, 1));
        detect(live(1, 0, 20));
        detect(live(2, 0, 40));
        detect(live(2, 1, 80));
        at(KICKOFF.plus(Duration.ofMinutes(110)));
        when(ratings.open(MATCH)).thenReturn(true);
        assertEquals(1, detect(fullTime(1, 1)), "the read that says FT also lowers the score");
        assertEquals("Hết trận: Man Utd 1 \u2013 1 Nottingham Forest", lastEvent().get("title"));
        assertEquals(List.of("GOAL", "GOAL", "GOAL", "FULL_TIME"), eventTypes(), "no GOAL_CANCELLED after FT");
    }

    @Test
    void scoreCorrectedWhileWaitingForTheRatingTabIsTheOneAnnounced() {
        detect(live(0, 0, 1));
        detect(live(2, 1, 80));
        Instant whistle = KICKOFF.plus(Duration.ofMinutes(110));
        at(whistle);
        assertEquals(0, detect(fullTime(2, 1)), "tab not open yet");
        at(whistle.plus(Duration.ofMinutes(3)));
        assertEquals(0, detect(fullTime(2, 2)), "late correction while waiting: no GOAL after FT");
        at(whistle.plus(Duration.ofMinutes(5)));
        when(ratings.open(MATCH)).thenReturn(true);
        assertEquals(1, detect(fullTime(2, 2)));
        assertEquals("Hết trận: Man Utd 2 \u2013 2 Nottingham Forest", lastEvent().get("title"));
        assertEquals(List.of("GOAL", "FULL_TIME"), eventTypes());
    }

    @Test
    void withoutLiveDataTheFinishedFixtureScoreIsUsed() {
        detect(live(0, 0, 1));
        detect(live(2, 1, 80));
        Instant whistle = KICKOFF.plus(Duration.ofMinutes(110));
        at(whistle);
        detect(fullTime(2, 1));
        at(whistle.plus(Duration.ofMinutes(15)));
        MatchSnapshot finishedInDb = new MatchSnapshot(MATCH, HOME, AWAY, "Manchester United FC", "Nottingham Forest FC",
                KICKOFF, "FINISHED", 3, 1, null, null, null, null, null);
        assertEquals(1, detect(finishedInDb));
        assertEquals("Hết trận: Man Utd 3 \u2013 1 Nottingham Forest", lastEvent().get("title"));
    }

    @Test
    void dbFinishesFirstWithAnotherScoreGivesOneFullTimeAndNoGoalOrCancel() {
        detect(live(0, 0, 1));
        detect(live(0, 3, 85));
        Instant whistle = KICKOFF.plus(Duration.ofMinutes(110));
        at(whistle);
        // football-data says FINISHED 0-4 while FPL still says LIVE 0-3 (read between the two jobs).
        MatchSnapshot dbAheadOfFpl = new MatchSnapshot(MATCH, HOME, AWAY, "Manchester United FC", "Nottingham Forest FC",
                KICKOFF, "FINISHED", 0, 4, "LIVE", 0, 3, 90, now(), goals(0, 3), List.of());
        assertEquals(0, detect(dbAheadOfFpl));
        // LiveScoreService then moves the live state to FT with the DB score.
        at(whistle.plusSeconds(30));
        MatchSnapshot liveFtFromDb = new MatchSnapshot(MATCH, HOME, AWAY, "Manchester United FC", "Nottingham Forest FC",
                KICKOFF, "FINISHED", 0, 4, "FT", 0, 4, 90, now(), goals(0, 3), List.of());
        assertEquals(0, detect(liveFtFromDb));
        at(whistle.plus(Duration.ofMinutes(5)));
        when(ratings.open(MATCH)).thenReturn(true);
        assertEquals(1, detect(liveFtFromDb));
        assertEquals("Hết trận: Man Utd 0 \u2013 4 Nottingham Forest", lastEvent().get("title"));
        // FPL later still at 0-3 with minute 90: nothing more.
        at(whistle.plus(Duration.ofMinutes(6)));
        assertEquals(0, detect(liveFtFromDb));
        assertEquals(List.of("GOAL", "FULL_TIME"), eventTypes(), "exactly one full time, no goal for 0-4");
    }

    private MatchSnapshot liveFetched(int home, int away, int minute, Instant fetchedAt) {
        return new MatchSnapshot(MATCH, HOME, AWAY, "Manchester United FC", "Nottingham Forest FC", KICKOFF, "SCHEDULED",
                null, null, "LIVE", home, away, minute, fetchedAt);
    }

    /** Linux clocks have nanoseconds, DATETIME(6) keeps microseconds: …123456100 rounds down, …123456900 up. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(longs = {123_456_100L, 123_456_900L})
    void fetchTimesWithNanosecondsNeedTwoFetchesToCancelAGoal(long nanos) {
        detect(live(0, 0, 1));
        detect(live(1, 0, 24));
        Instant fetch = now().plusSeconds(20).truncatedTo(java.time.temporal.ChronoUnit.SECONDS).plusNanos(nanos);
        for (int i = 0; i < 3; i++) {
            at(now().plusSeconds(15));
            assertEquals(0, detect(liveFetched(0, 0, 26, fetch)), "tick " + i + " re-reads one fetch");
        }
        at(now().plusSeconds(15));
        assertEquals(1, detect(liveFetched(0, 0, 26, fetch.plusSeconds(30))), "a second fetch confirms");
        at(now().plusSeconds(15));
        assertEquals(0, detect(liveFetched(0, 0, 27, fetch.plusSeconds(60))));
        assertEquals(List.of("GOAL", "GOAL_CANCELLED"), eventTypes());
    }

    @Test
    void aTickWithNothingNewOpensNoWriteTransaction() {
        CountingTransactions counting = new CountingTransactions(transactionManager);
        PushEventDetector counted = new PushEventDetector(settings, repository, events, source, ratings, counting, clock);
        MatchSnapshot baseline = live(1, 0, 30);
        assertEquals(0, counted.process(List.of(baseline), now()));
        int afterBaseline = counting.count;
        assertTrue(afterBaseline >= 1, "the first sighting is written");
        assertEquals(0, counted.process(List.of(baseline), now()));
        assertEquals(0, counted.process(List.of(live(1, 0, 31)), now()));
        assertEquals(afterBaseline, counting.count, "unchanged reads open no transaction");
        assertEquals(1, counted.process(List.of(live(2, 0, 33)), now()));
        assertEquals(afterBaseline + 1, counting.count);
    }

    static final class CountingTransactions extends TransactionTemplate {
        int count;

        CountingTransactions(PlatformTransactionManager manager) { super(manager); }

        @Override
        public <T> T execute(TransactionCallback<T> action) {
            count++;
            return super.execute(action);
        }
    }

    @Test
    void matchSourceReadsOnlySeason2026AroundToday() {
        jdbc.update("INSERT INTO seasons VALUES (39, 2024)");
        jdbc.update("INSERT INTO fixtures (id, league_id, season_year, home_club_id, away_club_id, gameweek, match_date, "
                + "status, provider_status, payload_hash, synced_at) VALUES (900, 39, 2024, 1, 2, 18, DATE '2026-12-26', "
                + "'SCHEDULED', 'NS', ?, CURRENT_TIMESTAMP)", "0".repeat(64));
        fixture(702, OTHER, HOME, "SCHEDULED", "2027-01-10", "2027-01-10T15:00:00Z");
        List<Integer> ids = source.snapshots(now()).stream().map(MatchSnapshot::fixtureId).sorted().toList();
        assertEquals(List.of(MATCH, OTHER_MATCH), ids);
        MatchSnapshot match = source.snapshots(now()).stream().filter(m -> m.fixtureId() == MATCH).findFirst().orElseThrow();
        assertEquals(KICKOFF, match.kickoff());
        assertNull(match.home(), "no live data: null, not 0");
    }

    @Test
    void noTitleChangeOnceFullTimeIsCreated() {
        when(ratings.open(org.mockito.ArgumentMatchers.anyInt())).thenReturn(true);
        at(KICKOFF.plus(Duration.ofMinutes(25)));
        detect(live(0, 0, 1));
        detect(live(1, 0, 24));
        detect(fullTime(1, 0));
        assertEquals(List.of("GOAL", "FULL_TIME"), eventTypes());
        List<com.premierhub.live.LiveMatchState.GoalEvent> other = List.of(
                new com.premierhub.live.LiveMatchState.GoalEvent(12, 427, "Bryan Mbeumo", "home", false, null));
        detect(new MatchSnapshot(MATCH, HOME, AWAY, "Manchester United FC", "Nottingham Forest FC", KICKOFF, "SCHEDULED",
                null, null, "FT", 1, 0, 90, now(), other, List.of()));
        assertEquals("Bàn thắng! Bruno Fernandes ghi bàn",
                jdbc.queryForObject("SELECT title FROM push_events WHERE type = 'GOAL'", String.class));
    }
}
