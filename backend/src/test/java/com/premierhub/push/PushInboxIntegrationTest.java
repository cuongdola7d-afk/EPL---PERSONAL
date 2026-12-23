package com.premierhub.push;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** GET /api/push/inbox and POST /api/push/inbox/seen, plus the new fields of /config and /me. */
class PushInboxIntegrationTest extends PushIntegrationSupport {
    private static final String API = "/api/push";
    private static final int THIRD_MATCH = 702;

    @Autowired PushEvents events;
    @Autowired ObjectMapper objectMapper;

    private Cookie cookie;
    private long me;
    private long other;

    @BeforeEach
    void twoDevices() throws Exception {
        MvcResult first = mvc.perform(get(API + "/me")).andExpect(status().isOk()).andReturn();
        Cookie issued = first.getResponse().getCookie(PushDeviceKeys.COOKIE);
        assertNotNull(issued);
        cookie = new Cookie(issued.getName(), issued.getValue());
        mvc.perform(put(API + "/subscription").contentType(MediaType.APPLICATION_JSON)
                .content("{\"endpoint\":\"" + server.endpoint("me") + "\",\"keys\":{\"p256dh\":\""
                        + WebPushCrypto.base64Url(RECEIVER_PUBLIC) + "\",\"auth\":\"" + WebPushCrypto.base64Url(AUTH) + "\"}}")
                .cookie(cookie).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(put(API + "/follows/" + HOME).cookie(cookie).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(put(API + "/matches/" + OTHER_MATCH).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true}").cookie(cookie).with(csrf())).andExpect(status().isNoContent());
        me = jdbc.queryForObject("SELECT id FROM push_devices WHERE endpoint = ?", Long.class, server.endpoint("me"));
        fixture(THIRD_MATCH, FOURTH, OTHER, "SCHEDULED", "2026-12-26", "2026-12-26T17:30:00Z");
        other = device("other", server.endpoint("other"));
        follow(other, FOURTH);
        at(KICKOFF.minus(Duration.ofMinutes(20)));
    }

    private MatchSnapshot match(int fixtureId, int home, int away, String homeName, String awayName, Instant kickoff) {
        return new MatchSnapshot(fixtureId, home, away, homeName, awayName, kickoff, "SCHEDULED",
                null, null, null, null, null, null, null);
    }

    private final MatchSnapshot united = match(MATCH, HOME, AWAY, "Manchester United FC", "Nottingham Forest FC", KICKOFF);
    private final MatchSnapshot arsenal = match(OTHER_MATCH, OTHER, FOURTH, "Arsenal FC", "Chelsea FC",
            Instant.parse("2026-12-26T14:30:00Z"));
    private final MatchSnapshot chelsea = match(THIRD_MATCH, FOURTH, OTHER, "Chelsea FC", "Arsenal FC",
            Instant.parse("2026-12-26T17:30:00Z"));

    /** A "Sắp đá" event of the match, created now; returns its id. */
    private long kickoffEvent(MatchSnapshot m) {
        events.create(PushEvents.kickoff(m, now()), m, now());
        return jdbc.queryForObject("SELECT MAX(id) FROM push_events WHERE fixture_id = ?", Long.class, m.fixtureId());
    }

    private long goalEvent(MatchSnapshot m, int home, int away) {
        events.create(PushEvents.goal(m, PushGoals.normalize(List.of(), home, away), home, away, home + away, now()), m, now());
        return jdbc.queryForObject("SELECT MAX(id) FROM push_events WHERE fixture_id = ?", Long.class, m.fixtureId());
    }

    private JsonNode inbox() throws Exception {
        MvcResult result = mvc.perform(get(API + "/inbox").cookie(cookie))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private ResultActions seen(long eventId) throws Exception {
        return mvc.perform(post(API + "/inbox/seen").contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventId\":" + eventId + "}").cookie(cookie).with(csrf()));
    }

    private void later(int seconds) { at(now().plusSeconds(seconds)); }

    @Test
    void onlyMyNotificationsGroupedPerMatchNewestFirst() throws Exception {
        long unitedKickoff = kickoffEvent(united);
        later(60);
        long arsenalKickoff = kickoffEvent(arsenal);
        later(60);
        kickoffEvent(chelsea); // only the other device follows Chelsea
        later(60);
        long unitedGoal = goalEvent(united, 1, 0);

        JsonNode inbox = inbox();
        assertEquals(3, inbox.get("unread").asInt());
        JsonNode matches = inbox.get("matches");
        assertEquals(2, matches.size(), "the Chelsea home match is not mine");
        assertEquals(MATCH, matches.get(0).get("fixtureId").asInt(), "the match with the newest message first");
        assertEquals("Manchester United FC", matches.get(0).get("home").get("name").asText());
        assertEquals(AWAY, matches.get(0).get("away").get("id").asInt());
        JsonNode items = matches.get(0).get("items");
        assertEquals(List.of(unitedGoal, unitedKickoff), List.of(items.get(0).get("id").asLong(), items.get(1).get("id").asLong()));
        assertEquals("GOAL", items.get(0).get("type").asText());
        assertEquals("Bàn thắng cho Man Utd!", items.get(0).get("title").asText());
        assertEquals("Man Utd 1 \u2013 0 Nottingham Forest", items.get(0).get("body").asText());
        assertTrue(items.get(0).get("url").asText().startsWith("/"));
        assertNotNull(items.get(0).get("createdAt"));
        assertFalse(items.get(0).get("read").asBoolean());
        assertEquals(arsenalKickoff, matches.get(1).get("items").get(0).get("id").asLong());
        assertEquals("Arsenal FC", matches.get(1).get("home").get("name").asText());
    }

    @Test
    void expiredAndFailedAreShownTestAndDryRunAreNot() throws Exception {
        long expired = kickoffEvent(united);
        later(1);
        long failed = goalEvent(united, 1, 0);
        later(1);
        long dryRun = goalEvent(united, 2, 0);
        jdbc.update("UPDATE push_deliveries SET status = 'EXPIRED' WHERE event_id = ?", expired);
        jdbc.update("UPDATE push_deliveries SET status = 'FAILED' WHERE event_id = ?", failed);
        jdbc.update("UPDATE push_deliveries SET status = 'DRY_RUN' WHERE event_id = ?", dryRun);
        events.createTest(me, now());
        JsonNode items = inbox().get("matches").get(0).get("items");
        assertEquals(2, items.size());
        assertEquals(failed, items.get(0).get("id").asLong());
        assertEquals(expired, items.get(1).get("id").asLong());
        assertEquals(1, inbox().get("matches").size(), "the TEST message has no match and is not in the inbox");
    }

    @Test
    void eventsOfADryRunOrFromTheCodeBeforeTheInboxAreNotShown() throws Exception {
        long beforeTheInbox = kickoffEvent(united);
        later(1);
        long dryRun = goalEvent(united, 1, 0);
        later(1);
        long shown = goalEvent(united, 2, 0);
        jdbc.update("UPDATE push_events SET dry_run = NULL WHERE id = ?", beforeTheInbox); // inserted by the old code
        jdbc.update("UPDATE push_events SET dry_run = TRUE WHERE id = ?", dryRun);
        jdbc.update("UPDATE push_deliveries SET status = 'EXPIRED'"); // whatever the sender did with them
        JsonNode inbox = inbox();
        assertEquals(1, inbox.get("unread").asInt());
        assertEquals(1, inbox.get("matches").get(0).get("items").size());
        assertEquals(shown, inbox.get("matches").get(0).get("items").get(0).get("id").asLong());
        seen(dryRun).andExpect(status().isNoContent());
        assertEquals(1, inbox().get("unread").asInt(), "a dry-run event cannot move the mark either");
    }

    @Test
    void onlyTheLastThirtyDays() throws Exception {
        at(KICKOFF.minus(Duration.ofDays(31)));
        kickoffEvent(united);
        at(KICKOFF.minus(Duration.ofMinutes(20)));
        long recent = kickoffEvent(arsenal);
        JsonNode matches = inbox().get("matches");
        assertEquals(1, matches.size());
        assertEquals(recent, matches.get(0).get("items").get(0).get("id").asLong());
    }

    @Test
    void seenMarksUpToTheGivenMessageAndNotOneThatArrivedLater() throws Exception {
        kickoffEvent(united);
        later(1);
        long newest = kickoffEvent(arsenal);
        JsonNode loaded = inbox();
        assertEquals(2, loaded.get("unread").asInt());
        later(1);
        long arrivedMeanwhile = goalEvent(united, 1, 0); // after the browser loaded the inbox
        later(1);
        seen(newest).andExpect(status().isNoContent());
        JsonNode after = inbox();
        assertEquals(1, after.get("unread").asInt(), "the goal that came after the load stays unread");
        JsonNode united0 = after.get("matches").get(0).get("items").get(0);
        assertEquals(arrivedMeanwhile, united0.get("id").asLong());
        assertFalse(united0.get("read").asBoolean());
        assertTrue(after.get("matches").get(1).get("items").get(0).get("read").asBoolean());
        mvc.perform(get(API + "/me").cookie(cookie)).andExpect(jsonPath("$.unread").value(1));
    }

    @Test
    void theMarkOnlyMovesForward() throws Exception {
        long older = kickoffEvent(united);
        later(1);
        long newer = kickoffEvent(arsenal);
        seen(newer).andExpect(status().isNoContent());
        seen(older).andExpect(status().isNoContent());
        assertEquals(0, inbox().get("unread").asInt());
        assertEquals(newer, jdbc.queryForObject("SELECT inbox_seen_event_id FROM push_devices WHERE id = ?", Long.class, me));
    }

    @Test
    void anotherDevicesMessageCannotMoveMyMark() throws Exception {
        kickoffEvent(united);
        later(60);
        long notMine = kickoffEvent(chelsea);
        seen(notMine).andExpect(status().isNoContent());
        assertEquals(1, inbox().get("unread").asInt());
        assertEquals(null, jdbc.queryForObject("SELECT inbox_seen_at FROM push_devices WHERE id = ?", Object.class, me));
    }

    @Test
    void withoutACookieTheInboxIsEmptyAndSeenDoesNothing() throws Exception {
        kickoffEvent(united);
        mvc.perform(get(API + "/inbox"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unread").value(0))
                .andExpect(jsonPath("$.matches", hasSize(0)))
                .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(post(API + "/inbox/seen").contentType(MediaType.APPLICATION_JSON).content("{\"eventId\":1}").with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get(API + "/inbox").cookie(new Cookie(PushDeviceKeys.COOKIE, "not-a-device")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matches", hasSize(0)));
    }

    @Test
    void seenNeedsCsrfAndAnEventId() throws Exception {
        long id = kickoffEvent(united);
        mvc.perform(post(API + "/inbox/seen").contentType(MediaType.APPLICATION_JSON).content("{\"eventId\":" + id + "}")
                .cookie(cookie)).andExpect(status().isForbidden());
        mvc.perform(post(API + "/inbox/seen").contentType(MediaType.APPLICATION_JSON).content("{}").cookie(cookie).with(csrf()))
                .andExpect(status().isBadRequest());
        mvc.perform(post(API + "/inbox/seen").contentType(MediaType.APPLICATION_JSON).content("{\"eventId\":0}")
                .cookie(cookie).with(csrf())).andExpect(status().isBadRequest());
        assertEquals(1, inbox().get("unread").asInt());
    }

    // ---- /config and /me ----

    @Test
    void configIsVisibleWhenPushReallySends() throws Exception {
        mvc.perform(get(API + "/config"))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.visible").value(true));
    }

    @Test
    void meListsOnlyUnfinishedBellsWithClubNamesAndTheUnreadCount() throws Exception {
        kickoffEvent(united);
        mvc.perform(get(API + "/me").cookie(cookie))
                .andExpect(jsonPath("$.unread").value(1))
                .andExpect(jsonPath("$.preferences.redCards").value(true))
                .andExpect(jsonPath("$.matches", hasSize(1)))
                .andExpect(jsonPath("$.matches[0].fixtureId").value(OTHER_MATCH))
                .andExpect(jsonPath("$.matches[0].enabled").value(true))
                .andExpect(jsonPath("$.matches[0].home.id").value(OTHER))
                .andExpect(jsonPath("$.matches[0].home.name").value("Arsenal FC"))
                .andExpect(jsonPath("$.matches[0].away.name").value("Chelsea FC"));
        jdbc.update("UPDATE fixtures SET status = 'FINISHED' WHERE id = ?", OTHER_MATCH);
        mvc.perform(get(API + "/me").cookie(cookie)).andExpect(jsonPath("$.matches", hasSize(0)));
    }

    @Test
    void redCardsCanBeSwitchedOffAndOtherPreferencesStay() throws Exception {
        mvc.perform(put(API + "/preferences").contentType(MediaType.APPLICATION_JSON).content("{\"kickoff\":true,\"goals\":true,\"redCards\":false,\"fullTime\":true,\"night\":false}")
                .cookie(cookie).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(API + "/me").cookie(cookie))
                .andExpect(jsonPath("$.preferences.redCards").value(false))
                .andExpect(jsonPath("$.preferences.goals").value(true));
        mvc.perform(put(API + "/preferences").contentType(MediaType.APPLICATION_JSON)
                .content("{\"kickoff\":true,\"goals\":true,\"fullTime\":true,\"night\":false}")
                .cookie(cookie).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(API + "/me").cookie(cookie))
                .andExpect(jsonPath("$.preferences.redCards").value(false)); // an older page without redCards keeps it
    }
}
