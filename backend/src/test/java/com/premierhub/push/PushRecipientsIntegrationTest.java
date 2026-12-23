package com.premierhub.push;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

class PushRecipientsIntegrationTest extends PushIntegrationSupport {

    private Set<Long> recipientsOfLastEvent() {
        return new TreeSet<>(jdbc.queryForList("SELECT device_id FROM push_deliveries WHERE event_id = "
                + "(SELECT MAX(id) FROM push_events)", Long.class));
    }

    /** Baseline 0-0 then 1-0 at the given instant: one GOAL event. */
    private void goalAt(Instant instant) {
        at(instant);
        detect(live(0, 0, 1));
        detect(live(1, 0, 24));
    }

    @Test
    void everyFollowAndBellCombination() {
        long followsHome = device("followsHome", server.endpoint("a"));
        follow(followsHome, HOME);
        long followsAway = device("followsAway", server.endpoint("b"));
        follow(followsAway, AWAY);
        long followsBoth = device("followsBoth", server.endpoint("c"));
        follow(followsBoth, HOME);
        follow(followsBoth, AWAY);
        long followsOther = device("followsOther", server.endpoint("d"));
        follow(followsOther, OTHER);
        long bellOnly = device("bellOnly", server.endpoint("e"));
        bell(bellOnly, MATCH, true);
        long bellOffButFollows = device("bellOff", server.endpoint("f"));
        follow(bellOffButFollows, HOME);
        bell(bellOffButFollows, MATCH, false);
        long nothing = device("nothing", server.endpoint("g"));
        long bellOnOtherMatch = device("bellOtherMatch", server.endpoint("h"));
        bell(bellOnOtherMatch, OTHER_MATCH, true);
        follow(bellOnOtherMatch, OTHER);
        long bellOffOtherMatchFollowsHome = device("bellOffOther", server.endpoint("i"));
        bell(bellOffOtherMatchFollowsHome, OTHER_MATCH, false);
        follow(bellOffOtherMatchFollowsHome, HOME);
        long unsubscribed = device("unsubscribed", server.endpoint("j"));
        follow(unsubscribed, HOME);
        repository.clearSubscription(unsubscribed, now());

        goalAt(KICKOFF.plus(Duration.ofMinutes(25)));

        assertEquals(new TreeSet<>(List.of(followsHome, followsAway, followsBoth, bellOnly, bellOffOtherMatchFollowsHome)),
                recipientsOfLastEvent());
        assertEquals(5, jdbc.queryForObject("SELECT recipients FROM push_events WHERE type = 'GOAL'", Integer.class));
        assertFalse(recipientsOfLastEvent().contains(nothing));
    }

    @Test
    void followingBothClubsGivesOneNotification() {
        long both = device("both", server.endpoint("both"));
        follow(both, HOME);
        follow(both, AWAY);
        bell(both, MATCH, true);
        goalAt(KICKOFF.plus(Duration.ofMinutes(25)));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM push_deliveries WHERE device_id = ?", Integer.class, both));
    }

    @Test
    void eachNotificationTypeCanBeTurnedOff() {
        long all = device("all", server.endpoint("all"), true, true, true, false);
        long noKickoff = device("noKickoff", server.endpoint("nk"), false, true, true, false);
        long noGoals = device("noGoals", server.endpoint("ng"), true, false, true, false);
        long noFullTime = device("noFullTime", server.endpoint("nf"), true, true, false, false);
        for (long id : List.of(all, noKickoff, noGoals, noFullTime)) follow(id, HOME);

        at(KICKOFF.minus(Duration.ofMinutes(30)));
        detect(scheduled(KICKOFF, "SCHEDULED"));
        assertEquals(new TreeSet<>(List.of(all, noGoals, noFullTime)), recipientsOfLastEvent());

        at(KICKOFF.plus(Duration.ofMinutes(25)));
        detect(live(0, 0, 1));
        detect(live(1, 0, 24));
        assertEquals(new TreeSet<>(List.of(all, noKickoff, noFullTime)), recipientsOfLastEvent());

        detect(live(0, 0, 26));
        detect(live(0, 0, 26));
        assertEquals("GOAL_CANCELLED", eventTypes().get(eventTypes().size() - 1));
        assertEquals(new TreeSet<>(List.of(all, noKickoff, noFullTime)), recipientsOfLastEvent(),
                "a cancelled goal follows the goals option");

        at(KICKOFF.plus(Duration.ofMinutes(110)));
        detect(fullTime(0, 0));
        at(KICKOFF.plus(Duration.ofMinutes(125)));
        detect(fullTime(0, 0));
        assertEquals("FULL_TIME", eventTypes().get(eventTypes().size() - 1));
        assertEquals(new TreeSet<>(List.of(all, noKickoff, noGoals)), recipientsOfLastEvent());
    }

    @Test
    void nightWindowBoundariesInVietnamTime() {
        long day = device("day", server.endpoint("day"), true, true, true, false);
        long night = device("night", server.endpoint("night"), true, true, true, true);
        follow(day, HOME);
        follow(night, HOME);
        assertEquals(Set.of(day, night), goalAtVietnamTime(LocalDateTime.of(2026, 12, 27, 1, 59)));
        assertEquals(Set.of(night), goalAtVietnamTime(LocalDateTime.of(2026, 12, 27, 2, 0)));
        assertEquals(Set.of(night), goalAtVietnamTime(LocalDateTime.of(2026, 12, 27, 6, 59)));
        assertEquals(Set.of(day, night), goalAtVietnamTime(LocalDateTime.of(2026, 12, 27, 7, 0)));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM push_deliveries WHERE status <> 'PENDING'", Integer.class),
                "skipped devices get no delivery at all: nothing is held until morning");
    }

    private Set<Long> goalAtVietnamTime(LocalDateTime vietnam) {
        jdbc.update("DELETE FROM push_deliveries");
        jdbc.update("DELETE FROM push_events");
        jdbc.update("DELETE FROM push_match_states");
        goalAt(vietnam.atZone(PushSettings.VIETNAM).toInstant());
        return recipientsOfLastEvent();
    }
}
