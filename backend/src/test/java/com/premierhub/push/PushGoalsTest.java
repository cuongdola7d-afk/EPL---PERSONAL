package com.premierhub.push;

import com.premierhub.live.LiveMatchState.GoalEvent;
import com.premierhub.live.LiveMatchState.PlayerEvent;
import com.premierhub.live.LiveScoreService;
import com.premierhub.push.PushGoals.Goal;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Pure rules: scorer identities, names usable only when they match the score, titles. */
class PushGoalsTest {
    private static final String HOME = "Manchester United FC", AWAY = "Nottingham Forest FC";

    private static GoalEvent goal(int playerId, String name, String side, boolean ownGoal) {
        return new GoalEvent(playerId, playerId + 100, name, side, ownGoal, null);
    }

    @Test
    void sameScorerTwiceGetsTwoOccurrencesWhateverTheListOrder() {
        List<Goal> a = PushGoals.fromLive(List.of(goal(1, "Bruno Fernandes", "home", false),
                goal(2, "Bryan Mbeumo", "home", false), goal(1, "Bruno Fernandes", "home", false)));
        List<Goal> b = PushGoals.fromLive(List.of(goal(1, "Bruno Fernandes", "home", false),
                goal(1, "Bruno Fernandes", "home", false), goal(2, "Bryan Mbeumo", "home", false)));
        assertEquals(a, b, "identity does not depend on the order FPL lists the goals");
        assertEquals(List.of("p1|H|0|1", "p1|H|0|2", "p2|H|0|1"), a.stream().map(Goal::id).toList());
    }

    @Test
    void namesAreUsableOnlyWhenEachSideMatchesTheScore() {
        List<Goal> goals = PushGoals.fromLive(List.of(goal(1, "Bruno Fernandes", "home", false)));
        assertTrue(PushGoals.matches(goals, 1, 0));
        assertFalse(PushGoals.matches(goals, 2, 0), "one goal missing from the list");
        assertFalse(PushGoals.matches(goals, 1, 1));
        assertFalse(PushGoals.matches(PushGoals.fromLive(null), 1, 0), "no list at all");
    }

    @Test
    void unknownPlayerNameCountsAsNoName() {
        Goal unknown = PushGoals.fromLive(List.of(new GoalEvent(null, 999, LiveScoreService.UNKNOWN_PLAYER_NAME,
                "away", false, null))).get(0);
        assertFalse(unknown.named());
        assertEquals("e999|A|0|1", unknown.id());
    }

    @Test
    void newGoalsAreTheListMinusThoseAlreadyHandled() {
        List<Goal> seen = PushGoals.fromLive(List.of(goal(1, "Bruno Fernandes", "home", false)));
        List<Goal> now = PushGoals.fromLive(List.of(goal(2, "Bryan Mbeumo", "home", false),
                goal(1, "Bruno Fernandes", "home", false)));
        assertEquals(List.of("Bryan Mbeumo"), PushGoals.newGoals(seen, now, 1, 0).orElseThrow().stream()
                .map(Goal::name).toList());
        assertTrue(PushGoals.newGoals(seen, now, 0, 1).isEmpty(), "the side that scored must match");
    }

    @Test
    void anUnresolvedEarlierGoalMakesTheNewOneAmbiguous() {
        List<Goal> seen = PushGoals.normalize(List.of(), 1, 0); // 1-0 announced without a name
        List<Goal> now = PushGoals.fromLive(List.of(goal(1, "Bruno Fernandes", "home", false),
                goal(2, "Bryan Mbeumo", "home", false)));
        assertTrue(PushGoals.newGoals(seen, now, 1, 0).isEmpty(), "which of the two is new is unknown");
    }

    @Test
    void titles() {
        assertEquals("Bàn thắng! Bruno Fernandes ghi bàn", PushGoals.title(
                PushGoals.fromLive(List.of(goal(1, "Bruno Fernandes", "home", false))), HOME, AWAY));
        assertEquals("Bàn thắng! Murillo phản lưới", PushGoals.title(
                PushGoals.fromLive(List.of(goal(5, "Murillo", "home", true))), HOME, AWAY));
        assertEquals("Bàn thắng! Bruno Fernandes và Bryan Mbeumo ghi bàn", PushGoals.title(PushGoals.fromLive(List.of(
                goal(1, "Bruno Fernandes", "home", false), goal(2, "Bryan Mbeumo", "home", false))), HOME, AWAY));
        assertEquals("Bàn thắng! Bruno Fernandes ghi bàn, Murillo phản lưới", PushGoals.title(PushGoals.fromLive(List.of(
                goal(1, "Bruno Fernandes", "home", false), goal(5, "Murillo", "home", true))), HOME, AWAY));
        assertEquals("Bàn thắng! Bruno Fernandes ghi bàn", PushGoals.title(PushGoals.fromLive(List.of(
                goal(1, "Bruno Fernandes", "home", false), goal(1, "Bruno Fernandes", "home", false))), HOME, AWAY),
                "one scorer twice: the name once");
        assertEquals("Bàn thắng cho Man Utd!", PushGoals.title(PushGoals.normalize(List.of(), 1, 0), HOME, AWAY));
        assertEquals("Bàn thắng cho Man Utd và Nottingham Forest!",
                PushGoals.title(PushGoals.normalize(List.of(), 1, 1), HOME, AWAY));
    }

    @Test
    void encodeKeepsEverythingNeededToReviseLater() {
        List<Goal> goals = PushGoals.normalize(PushGoals.fromLive(List.of(goal(1, "Bruno | Fernandes", "home", false))), 2, 0);
        List<Goal> back = PushGoals.decode(PushGoals.encode(goals));
        assertEquals(goals.stream().map(Goal::id).toList(), back.stream().map(Goal::id).toList());
        assertEquals("Bruno   Fernandes", back.stream().filter(g -> g.key().equals("p1")).findFirst().orElseThrow().name(),
                "separator characters never reach the stored text");
        assertNull(PushGoals.decode(null));
    }

    @Test
    void revisionReplacesAChangedScorerAndFillsAMissingName() {
        List<Goal> seen = PushGoals.fromLive(List.of(goal(1, "Bruno Fernandes", "home", false)));
        List<Goal> now = PushGoals.fromLive(List.of(goal(2, "Bryan Mbeumo", "home", false)));
        Map<String, Goal> changed = PushGoals.revision(seen, now);
        assertEquals("Bryan Mbeumo", changed.get("p1|H|0|1").name());

        List<Goal> unnamed = PushGoals.normalize(List.of(), 1, 0);
        Map<String, Goal> filled = PushGoals.revision(unnamed, now);
        assertEquals("Bryan Mbeumo", filled.get("?|H|0|1").name());
        assertTrue(PushGoals.revision(now, now).isEmpty());
    }

    @Test
    void redCardsAreKeyedByPlayer() {
        List<PushGoals.Card> cards = PushGoals.cardsFromLive(List.of(
                new PlayerEvent(7, 107, "Murillo", "away", 1, 63),
                new PlayerEvent(null, 999, LiveScoreService.UNKNOWN_PLAYER_NAME, "away", 1, 70)));
        assertEquals(List.of("e999|A", "p7|A"), cards.stream().map(PushGoals.Card::id).toList());
        assertEquals("Thẻ đỏ! Murillo", PushGoals.redCardTitle(List.of(cards.get(1)), HOME, AWAY));
        assertEquals("Thẻ đỏ cho Nottingham Forest!", PushGoals.redCardTitle(cards, HOME, AWAY));
        assertEquals(cards, PushGoals.decodeCards(PushGoals.encodeCards(cards)));
    }
}
