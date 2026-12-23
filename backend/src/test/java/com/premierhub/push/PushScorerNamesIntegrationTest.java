package com.premierhub.push;

import com.premierhub.fpl.FplMappingReader.PlayerMapping;
import com.premierhub.fpl.FplMappingReader.TeamMapping;
import com.premierhub.live.FplLiveClient;
import com.premierhub.live.LiveScoreService;
import com.premierhub.live.LiveStreamService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Scorer names, own goals and red cards, through the real LiveScoreService with fake FPL JSON. The live job
 * fetches every 30 s, the detector ticks every 15 s.
 */
class PushScorerNamesIntegrationTest extends PushIntegrationSupport {
    private static final int FPL_HOME = 101, FPL_AWAY = 102;
    private static final int BRUNO = 426, MBEUMO = 427, GIBBS_WHITE = 507, MURILLO = 510, UNMAPPED = 999;
    private static final Map<Integer, PlayerMapping> PLAYERS = Map.of(
            BRUNO, new PlayerMapping(BRUNO, 11, "Bruno Borges Fernandes", "Bruno Fernandes", "test", null),
            MBEUMO, new PlayerMapping(MBEUMO, 12, "Bryan Mbeumo", "Bryan Mbeumo", "test", null),
            GIBBS_WHITE, new PlayerMapping(GIBBS_WHITE, 22, "Morgan Gibbs-White", "Morgan Gibbs-White", "test", null),
            MURILLO, new PlayerMapping(MURILLO, 23, "Murillo Santiago Costa dos Santos", "Murillo", "test", null));
    private static final String MU = "Man Utd", NF = "Nottingham Forest";

    @Autowired ObjectMapper objectMapper;
    @Autowired PushSettings settings;
    @Autowired PushEvents events;
    @Autowired TransactionTemplate transactions;

    private final Deque<Optional<String>> fplAnswers = new ArrayDeque<>();
    private LiveScoreService live;
    private PushMatchSource source;
    private PushEventDetector detector2;
    private long fan;

    @BeforeEach
    void realLiveScoreService() {
        fan = device("fan", server.endpoint("fan"));
        follow(fan, HOME);
        at(KICKOFF.plus(Duration.ofMinutes(1)));
        startLiveJob();
        detector2 = detector;
        fetch(0, 0, 1);
        tick(); // baseline 0-0
    }

    /** A fresh LiveScoreService, as after a restart: it has nothing in memory. */
    private void startLiveJob() {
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
        live = new LiveScoreService(jdbc, fpl, new LiveStreamService(20, 1_800_000L, false, 3_600_000L, shared),
                objectMapper, shared, teams, PLAYERS, true, "", List.of());
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("liveScoreService", live);
        source = new PushMatchSource(jdbc, beans.getBeanProvider(LiveScoreService.class));
    }

    // ---- fake FPL JSON ----

    private static String el(int element, int value) { return "{\"element\":" + element + ",\"value\":" + value + "}"; }

    private static String stat(String identifier, String home, String away) {
        return "{\"identifier\":\"" + identifier + "\",\"h\":[" + home + "],\"a\":[" + away + "]}";
    }

    private static String scored(String home, String away) { return stat("goals_scored", home, away); }

    /** Own goals by players of each team: an own goal "h" is a goal for the away side. */
    private static String ownGoals(String home, String away) { return stat("own_goals", home, away); }

    private static String reds(String home, String away) { return stat("red_cards", home, away); }

    private void fetch(int home, int away, int minute, String... stats) { answer(home, away, minute, false, stats); }

    private void finalWhistle(int home, int away, String... stats) { answer(home, away, 90, true, stats); }

    private void answer(int home, int away, int minute, boolean finished, String... stats) {
        at(now().plusSeconds(1));
        fplAnswers.add(Optional.of("[{\"team_h\":" + FPL_HOME + ",\"team_a\":" + FPL_AWAY + ",\"started\":true,"
                + "\"finished\":false,\"finished_provisional\":" + finished + ",\"minutes\":" + minute
                + ",\"team_h_score\":" + home + ",\"team_a_score\":" + away
                + ",\"kickoff_time\":\"2026-12-26T12:00:00Z\",\"stats\":[" + String.join(",", stats) + "]}]"));
        assertTrue(live.pollOnce(), "fetch succeeded");
    }

    private void failedFetch() {
        at(now().plusSeconds(1));
        fplAnswers.add(Optional.empty());
        assertEquals(false, live.pollOnce(), "fetch failed");
    }

    /** One detector tick, 15 s later. */
    private int tick() {
        at(now().plusSeconds(15));
        return detector2.process(source.snapshots(now()), now());
    }

    private List<Map<String, Object>> rows(String type) {
        return jdbc.queryForList("SELECT * FROM push_events WHERE type = ? ORDER BY created_at, id", type);
    }

    private Map<String, Object> only(String type) {
        List<Map<String, Object>> found = rows(type);
        assertEquals(1, found.size(), type + " events");
        return found.get(0);
    }

    private Map<String, Object> state() {
        return jdbc.queryForMap("SELECT * FROM push_match_states WHERE fixture_id = ?", MATCH);
    }

    private static String body(int home, int away, int minute) {
        return MU + " " + home + " \u2013 " + away + " " + NF + " \u00b7 " + minute + "\u2019";
    }

    // ---- names ----

    @Test
    void aGoalWithItsScorerIsSentAtOnce() {
        fetch(1, 0, 24, scored(el(BRUNO, 1), ""));
        assertEquals(1, tick());
        Map<String, Object> goal = only("GOAL");
        assertEquals("Bàn thắng! Bruno Fernandes ghi bàn", goal.get("title"));
        assertEquals(body(1, 0, 24), goal.get("body"));
        assertEquals(1, deliveries("GOAL"));
    }

    @Test
    void namesInTheNextFetchAreUsed() {
        fetch(1, 0, 24);
        assertEquals(0, tick(), "no names yet: wait");
        assertEquals(0, tick(), "same fetch again: still waiting");
        assertNotNull(state().get("goal_wait_since"), "the wait is in the database");
        fetch(1, 0, 25, scored(el(BRUNO, 1), ""));
        assertEquals(1, tick());
        Map<String, Object> goal = only("GOAL");
        assertEquals("Bàn thắng! Bruno Fernandes ghi bàn", goal.get("title"));
        assertEquals(body(1, 0, 25), goal.get("body"));
        assertNull(state().get("goal_wait_since"));
    }

    @Test
    void aNewerFetchStillWithoutNamesSendsTheGoalWithoutNames() {
        fetch(1, 0, 24);
        assertEquals(0, tick());
        fetch(1, 0, 25);
        assertEquals(1, tick());
        assertEquals("Bàn thắng cho Man Utd!", only("GOAL").get("title"));
        assertEquals(body(1, 0, 25), only("GOAL").get("body"));
    }

    @Test
    void anUnknownScorerIsNoNameAndStaysWithoutOne() {
        fetch(0, 1, 24, scored("", el(UNMAPPED, 1)));
        assertEquals(0, tick(), "an unmapped player has no name: wait");
        fetch(0, 1, 25, scored("", el(UNMAPPED, 1)));
        assertEquals(1, tick());
        fetch(0, 1, 26, scored("", el(UNMAPPED, 1)));
        assertEquals(0, tick());
        assertEquals("Bàn thắng cho Nottingham Forest!", only("GOAL").get("title"));
    }

    @Test
    void withoutAnyNewerFetchTheGoalGoesOutAfterSixtySeconds() {
        fetch(1, 0, 24);
        assertEquals(0, tick());
        for (int i = 0; i < 3; i++) assertEquals(0, tick(), "tick " + i + " is inside the 60 s");
        assertEquals(1, tick());
        assertEquals("Bàn thắng cho Man Utd!", only("GOAL").get("title"));
        assertEquals(0, tick());
    }

    @Test
    void aFailedLaterFetchStillSendsTheGoalAfterSixtySeconds() {
        fetch(1, 0, 24);
        assertEquals(0, tick());
        failedFetch();
        assertEquals(0, tick());
        failedFetch();
        int sent = 0;
        for (int i = 0; i < 4; i++) sent += tick();
        assertEquals(1, sent);
        assertEquals("Bàn thắng cho Man Utd!", only("GOAL").get("title"));
    }

    @Test
    void anOwnGoalNamesThePlayerWhoPutItIn() {
        fetch(1, 0, 33, ownGoals("", el(MURILLO, 1)));
        assertEquals(1, tick());
        assertEquals("Bàn thắng! Murillo phản lưới", only("GOAL").get("title"));
        assertEquals(body(1, 0, 33), only("GOAL").get("body"));
    }

    @Test
    void twoGoalsInOneFetchAreOneMessage() {
        fetch(1, 1, 40, scored(el(BRUNO, 1), el(GIBBS_WHITE, 1)));
        assertEquals(1, tick());
        assertEquals("Bàn thắng! Bruno Fernandes và Morgan Gibbs-White ghi bàn", only("GOAL").get("title"));
        assertEquals(body(1, 1, 40), only("GOAL").get("body"));
    }

    @Test
    void aGoalAndAnOwnGoalInOneFetch() {
        fetch(2, 0, 40, scored(el(BRUNO, 1), ""), ownGoals("", el(MURILLO, 1)));
        assertEquals(1, tick());
        assertEquals("Bàn thắng! Bruno Fernandes ghi bàn, Murillo phản lưới", only("GOAL").get("title"));
    }

    @Test
    void theSameScorerTwiceIsNamedOnce() {
        fetch(2, 0, 40, scored(el(BRUNO, 2), ""));
        assertEquals(1, tick());
        assertEquals("Bàn thắng! Bruno Fernandes ghi bàn", only("GOAL").get("title"));
        fetch(3, 0, 70, scored(el(BRUNO, 3), ""));
        assertEquals(1, tick(), "his third goal is a new message");
        assertEquals("Bàn thắng! Bruno Fernandes ghi bàn", rows("GOAL").get(1).get("title"));
        assertEquals(body(3, 0, 70), rows("GOAL").get(1).get("body"));
    }

    @Test
    void theOrderOfFplsListDoesNotMakeANewGoal() {
        fetch(2, 0, 40, scored(el(BRUNO, 1) + "," + el(MBEUMO, 1), ""));
        assertEquals(1, tick());
        fetch(2, 0, 41, scored(el(MBEUMO, 1) + "," + el(BRUNO, 1), ""));
        assertEquals(0, tick());
        assertEquals(List.of("GOAL"), eventTypes());
        assertEquals("Bàn thắng! Bruno Fernandes và Bryan Mbeumo ghi bàn", only("GOAL").get("title"));
    }

    @Test
    void aCancelledGoalThenAnotherGoalNamesTheNewScorer() {
        fetch(1, 0, 24, scored(el(BRUNO, 1), ""));
        tick();
        fetch(0, 0, 26);
        tick();
        fetch(0, 0, 27);
        assertEquals(1, tick());
        assertEquals("Bàn thắng bị hủy", only("GOAL_CANCELLED").get("title"));
        assertNull(only("GOAL").get("scorers"), "which goal was cancelled is unknown: its title is frozen");
        fetch(1, 0, 30, scored(el(MBEUMO, 1), ""));
        assertEquals(1, tick());
        assertEquals("Bàn thắng! Bryan Mbeumo ghi bàn", rows("GOAL").get(1).get("title"));
        assertEquals("Bàn thắng! Bruno Fernandes ghi bàn", rows("GOAL").get(0).get("title"));
        assertEquals(List.of("GOAL", "GOAL_CANCELLED", "GOAL"), eventTypes());
    }

    @Test
    void theSameScorerAgainAfterACancelIsANewGoal() {
        fetch(1, 0, 24, scored(el(BRUNO, 1), ""));
        tick();
        fetch(0, 0, 26);
        tick();
        fetch(0, 0, 27);
        tick();
        fetch(1, 0, 31, scored(el(BRUNO, 1), ""));
        assertEquals(1, tick());
        assertEquals(List.of("GOAL", "GOAL_CANCELLED", "GOAL"), eventTypes());
    }

    @Test
    void anotherScorerAfterSendingFixesTheTitleWithoutResending() {
        fetch(1, 0, 24, scored(el(BRUNO, 1), ""));
        tick();
        fetch(1, 0, 27, scored(el(MBEUMO, 1), ""));
        assertEquals(0, tick(), "nothing is sent again");
        assertEquals("Bàn thắng! Bryan Mbeumo ghi bàn", only("GOAL").get("title"));
        assertEquals(1, deliveries("GOAL"));
        assertEquals(body(1, 0, 24), only("GOAL").get("body"), "the score line stays");
    }

    @Test
    void aGoalSentWithoutNamesGetsItsNameLater() {
        fetch(1, 0, 24);
        tick();
        fetch(1, 0, 25);
        assertEquals(1, tick());
        assertEquals("Bàn thắng cho Man Utd!", only("GOAL").get("title"));
        fetch(1, 0, 27, scored(el(BRUNO, 1), ""));
        assertEquals(0, tick());
        assertEquals("Bàn thắng! Bruno Fernandes ghi bàn", only("GOAL").get("title"));
        assertEquals(1, deliveries("GOAL"));
    }

    @Test
    void theFinalWhistleReadStillFixesTheTitleBeforeFullTimeIsCreated() {
        fetch(1, 0, 24, scored(el(BRUNO, 1), ""));
        tick();
        finalWhistle(1, 0, scored(el(MBEUMO, 1), ""));
        assertEquals(0, tick(), "the rating tab is closed and the wait is not over: no Hết trận yet");
        assertEquals("Bàn thắng! Bryan Mbeumo ghi bàn", only("GOAL").get("title"));
        assertEquals(1, deliveries("GOAL"));
        when(ratings.open(anyInt())).thenReturn(true);
        assertEquals(1, tick());
        assertEquals("Hết trận: Man Utd 1 \u2013 0 Nottingham Forest", only("FULL_TIME").get("title"));
        assertEquals("Bạn chấm mấy điểm?", only("FULL_TIME").get("body"));
        assertEquals(false, live.pollOnce(), "the live job stops fetching a finished match");
    }

    // ---- the wait ----

    @Test
    void backToTheOldScoreDuringTheWaitSendsNothing() {
        fetch(1, 0, 24);
        assertEquals(0, tick());
        fetch(0, 0, 25);
        int sent = 0;
        for (int i = 0; i < 6; i++) sent += tick();
        assertEquals(0, sent);
        assertEquals(List.of(), eventTypes());
        assertNull(state().get("goal_wait_since"));
    }

    @Test
    void anotherGoalDuringTheWaitIsTheSameMessage() {
        fetch(1, 0, 24);
        assertEquals(0, tick());
        fetch(2, 0, 25, scored(el(BRUNO, 1) + "," + el(MBEUMO, 1), ""));
        assertEquals(1, tick());
        assertEquals("Bàn thắng! Bruno Fernandes và Bryan Mbeumo ghi bàn", only("GOAL").get("title"));
        assertEquals(body(2, 0, 25), only("GOAL").get("body"));
    }

    @Test
    void theFinalWhistleDuringTheWaitDropsTheGoal() {
        when(ratings.open(anyInt())).thenReturn(true);
        fetch(1, 0, 90);
        assertEquals(0, tick());
        finalWhistle(1, 0);
        assertEquals(1, tick());
        assertEquals(List.of("FULL_TIME"), eventTypes());
        assertEquals("Hết trận: Man Utd 1 \u2013 0 Nottingham Forest", only("FULL_TIME").get("title"));
    }

    @Test
    void aRestartDuringTheWaitKeepsWaitingAndUsesTheNames() {
        fetch(1, 0, 24);
        assertEquals(0, tick());
        Timestamp waitSince = (Timestamp) state().get("goal_wait_since");
        startLiveJob(); // the live job restarts with nothing in memory
        detector2 = new PushEventDetector(settings, repository, events, source, ratings, transactions, clock);
        fetch(1, 0, 25, scored(el(BRUNO, 1), ""));
        assertEquals(1, tick());
        assertEquals("Bàn thắng! Bruno Fernandes ghi bàn", only("GOAL").get("title"));
        assertNotNull(waitSince);
    }

    @Test
    void aRestartDuringTheWaitWithoutNamesStillSendsOnce() {
        fetch(1, 0, 24);
        assertEquals(0, tick());
        startLiveJob();
        PushEventDetector first = detector2;
        detector2 = new PushEventDetector(settings, repository, events, source, ratings, transactions, clock);
        fetch(1, 0, 25);
        assertEquals(1, tick());
        assertEquals(0, first.process(source.snapshots(now()), now()), "the old instance sees it is done");
        assertEquals("Bàn thắng cho Man Utd!", only("GOAL").get("title"));
    }

    // ---- red cards ----

    @Test
    void aNewRedCardIsSentOnce() {
        fetch(0, 0, 50, reds("", el(MURILLO, 1)));
        assertEquals(1, tick());
        Map<String, Object> card = only("RED_CARD");
        assertEquals("Thẻ đỏ! Murillo", card.get("title"));
        assertEquals(body(0, 0, 50), card.get("body"));
        assertEquals(1, deliveries("RED_CARD"));
        fetch(0, 0, 51, reds("", el(MURILLO, 1)));
        assertEquals(0, tick(), "the same card again");
        fetch(0, 0, 52);
        assertEquals(0, tick(), "FPL removes it");
        fetch(0, 0, 53, reds("", el(MURILLO, 1)));
        assertEquals(0, tick(), "and adds it back: still one per player");
        assertEquals(List.of("RED_CARD"), eventTypes());
    }

    @Test
    void aRedCardWithoutANameNamesTheTeam() {
        fetch(0, 0, 50, reds("", el(UNMAPPED, 1)));
        assertEquals(1, tick());
        assertEquals("Thẻ đỏ cho Nottingham Forest!", only("RED_CARD").get("title"));
    }

    @Test
    void aRedCardAlreadyThereAtTheFirstSightingIsNotSent() {
        jdbc.update("DELETE FROM push_match_states");
        startLiveJob();
        fetch(0, 0, 60, reds(el(MBEUMO, 1), ""));
        assertEquals(0, tick());
        fetch(0, 0, 61, reds(el(MBEUMO, 1), ""));
        assertEquals(0, tick());
        assertEquals(List.of(), eventTypes());
    }

    @Test
    void aRedCardInTheFinalWhistleReadIsNotSent() {
        when(ratings.open(anyInt())).thenReturn(true);
        finalWhistle(0, 0, reds("", el(MURILLO, 1)));
        assertEquals(1, tick());
        assertEquals(List.of("FULL_TIME"), eventTypes());
    }

    @Test
    void aGoalAndARedCardInOneFetchAreBothCreatedWithTheGoalNewer() throws Exception {
        fetch(1, 0, 55, scored(el(BRUNO, 1), ""), reds("", el(MURILLO, 1)));
        assertEquals(2, tick());
        assertEquals(List.of("RED_CARD", "GOAL"), jdbc.queryForList(
                "SELECT type FROM push_events ORDER BY created_at, id", String.class));
        Timestamp card = (Timestamp) only("RED_CARD").get("created_at");
        Timestamp goal = (Timestamp) only("GOAL").get("created_at");
        assertTrue(goal.after(card), "the goal is the newer event");
        assertEquals(body(1, 0, 55), only("RED_CARD").get("body"));
        sender.drain(Duration.ofSeconds(10));
        assertEquals("SENT", jdbc.queryForObject("SELECT d.status FROM push_deliveries d JOIN push_events e "
                + "ON e.id = d.event_id WHERE e.type = 'GOAL'", String.class));
        assertEquals("EXPIRED", jdbc.queryForObject("SELECT d.status FROM push_deliveries d JOIN push_events e "
                + "ON e.id = d.event_id WHERE e.type = 'RED_CARD'", String.class),
                "the older card never covers the goal in the match's notification slot");
    }

    @Test
    void redCardsCanBeTurnedOff() {
        jdbc.update("UPDATE push_devices SET red_cards_enabled = FALSE WHERE id = ?", fan);
        long other = device("other", server.endpoint("other"));
        follow(other, AWAY);
        fetch(0, 0, 50, reds("", el(MURILLO, 1)));
        assertEquals(1, tick());
        assertEquals(1, deliveries("RED_CARD"));
        assertEquals(other, jdbc.queryForObject("SELECT device_id FROM push_deliveries", Long.class));
    }
}
