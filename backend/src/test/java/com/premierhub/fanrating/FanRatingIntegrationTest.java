package com.premierhub.fanrating;

import com.premierhub.accounts.AuthRateLimitSettings;
import com.premierhub.accounts.AuthRateLimiter;
import com.premierhub.accounts.AuthRateLimiterTestSupport;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:fan-rating-it;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema.sql,classpath:auth-schema.sql,classpath:fantasy-gameweek-schema.sql,classpath:fantasy-entry-schema.sql,classpath:fantasy-result-schema.sql,classpath:fan-rating-schema.sql",
        "premierhub.fan-rating.enabled=true",
        "PREMIERHUB_FAN_RATING_GUEST_SECRET=00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff",
        "premierhub.grid.enabled=false",
        "premierhub.wordle.enabled=false",
        "premierhub.minigame.enabled=false",
        "premierhub.auth-proxy.enabled=false",
        "PREMIERHUB_GOOGLE_CLIENT_ID=",
        "PREMIERHUB_GOOGLE_CLIENT_SECRET=",
        "PREMIERHUB_CORS_ALLOWED_ORIGINS=https://prismaxi.vercel.app",
        "logging.level.root=WARN",
        "debug=false"
})
@AutoConfigureMockMvc
@Import(FanRatingIntegrationTest.TestLimiter.class)
@ExtendWith(OutputCaptureExtension.class)
class FanRatingIntegrationTest {
    @TestConfiguration(proxyBeanMethods = false)
    static class TestLimiter {
        @Bean AtomicLong fanRatingLimiterTime() { return new AtomicLong(); }
        @Bean @Primary AuthRateLimiter testLimiter(AuthRateLimitSettings settings, AtomicLong time) {
            return AuthRateLimiterTestSupport.withTicker(settings, time::get);
        }
    }

    private static final String API = "/api/fan-ratings";
    private static final int HOME = 1, AWAY = 2, OTHER = 3;
    private static final int MATCH = 500, SCHEDULED = 501, NO_MINUTES = 502, PROVISIONAL = 503;
    private static final Instant KICKOFF = Instant.parse("2026-12-20T16:30:00Z");
    private static final Instant OPEN_TIME = Instant.parse("2026-12-21T10:00:00Z");
    private static final Instant CLOSES_AT = KICKOFF.plus(Duration.ofDays(7));

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AtomicLong fanRatingLimiterTime;
    @MockitoBean(name = "fanRatingClock") Clock clock;
    private final AtomicReference<Instant> time = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        fanRatingLimiterTime.addAndGet(Duration.ofDays(1).toNanos()); // fresh rate-limit window per test
        for (String table : List.of("fan_rating_scores", "fan_rating_ballots", "fpl_provisional_player_stats",
                "manual_fixture_player_stats", "football_data_fixtures", "fixtures", "players", "clubs",
                "accounts", "seasons")) {
            jdbc.update("DELETE FROM " + table);
        }
        time.set(OPEN_TIME);
        when(clock.instant()).thenAnswer(invocation -> time.get());
        jdbc.update("INSERT INTO accounts VALUES (101,'a@example.test','Player A',NULL,'USER',CURRENT_TIMESTAMP),"
                + "(102,'b@example.test','Player B',NULL,'USER',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO seasons VALUES (39, 2026)");
        jdbc.update("INSERT INTO clubs (id, name) VALUES (1,'Home FC'),(2,'Away FC'),(3,'Other FC')");
        jdbc.update("INSERT INTO players VALUES (11,'Alpha'),(12,'Home Twelve'),(13,'Home Thirteen'),(14,'Nine Minutes'),"
                + "(15,'Bench'),(16,'Home Sixteen'),(21,'Away TwentyOne'),(22,'Bravo'),(31,'Other ThirtyOne')");
        fixture(MATCH, HOME, AWAY, "FINISHED", "2026-12-20", "2026-12-20T16:30:00Z");
        fixture(SCHEDULED, HOME, OTHER, "SCHEDULED", "2026-12-27", "2026-12-27T15:00:00Z");
        fixture(NO_MINUTES, OTHER, AWAY, "FINISHED", "2026-12-20", "2026-12-20T12:00:00Z");
        fixture(PROVISIONAL, AWAY, OTHER, "FINISHED", "2026-12-20", "2026-12-20T20:00:00Z");
        official(MATCH, 11, HOME, "PLAYED", 90, "7.00");
        official(MATCH, 12, HOME, "PLAYED", 45, "6.00");
        official(MATCH, 13, HOME, "PLAYED", 10, "8.00");
        official(MATCH, 14, HOME, "PLAYED", 9, "6.50");
        official(MATCH, 15, HOME, "DID_NOT_PLAY", null, null);
        official(MATCH, 16, HOME, "PLAYED", 60, "7.00");
        official(MATCH, 21, AWAY, "PLAYED", 90, "7.50");
        official(MATCH, 22, AWAY, "PLAYED", 30, "6.00");
        provisional(PROVISIONAL, 21, AWAY, 12);
        provisional(PROVISIONAL, 31, OTHER, 90);
    }

    // ---------- locking and score validation ----------

    @Test
    void locksBallotAcceptingHalfStepsAndRejectingInvalidScores() throws Exception {
        for (String bad : List.of("0.5", "10.5", "7.3", "0", "-1")) {
            mvc.perform(ballot(MATCH, HOME, "{\"scores\":[{\"playerId\":11,\"score\":" + bad + "}]}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_SCORE"))
                    .andExpect(header().doesNotExist("Set-Cookie"));
        }
        Cookie issued = issuedGuestCookie();
        mvc.perform(ballot(MATCH, HOME,
                        "{\"scores\":[{\"playerId\":11,\"score\":1.0},{\"playerId\":12,\"score\":7.5},{\"playerId\":13,\"score\":10}]}")
                        .cookie(issued))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.clubId").value(HOME))
                .andExpect(jsonPath("$.playerIds", hasSize(4)))
                .andExpect(jsonPath("$.myBallot.scores", hasSize(3)))
                .andExpect(jsonPath("$.myBallot.scores[0].score").value(1.0))
                .andExpect(jsonPath("$.myBallot.scores[1].score").value(7.5))
                .andExpect(jsonPath("$.myBallot.scores[2].score").value(10.0))
                .andExpect(jsonPath("$.fan.players[0].average").value(nullValue()))
                .andExpect(jsonPath("$.fan.players[0].count").value(1));
        String cookieValue = issued.getValue();
        var row = jdbc.queryForMap("SELECT account_id, guest_key FROM fan_rating_ballots");
        assertNull(row.get("account_id"));
        String stored = (String) row.get("guest_key");
        assertTrue(stored.matches("[0-9a-f]{64}"));
        assertFalse(stored.contains(cookieValue));
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM fan_rating_scores", Integer.class));
    }

    @Test
    void databaseAlsoRejectsScoresOffTheHalfStep() {
        jdbc.update("INSERT INTO fan_rating_ballots (id, fixture_id, club_id, guest_key, locked_at) VALUES (9, 500, 1, ?, CURRENT_TIMESTAMP)",
                "f".repeat(64));
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("INSERT INTO fan_rating_scores VALUES (9, 11, 7.3)"));
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("INSERT INTO fan_rating_scores VALUES (9, 11, 10.5)"));
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("INSERT INTO fan_rating_ballots (fixture_id, club_id, locked_at) VALUES (500, 1, CURRENT_TIMESTAMP)"));
        jdbc.update("INSERT INTO fan_rating_scores VALUES (9, 11, 9.5)");
    }

    @Test
    void secondSubmitReturnsAlreadyLockedWithTheExistingBallot() throws Exception {
        Cookie guest = guest(1);
        mvc.perform(ballot(MATCH, HOME, score(11, "8.0")).cookie(guest)).andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(ballot(MATCH, HOME, score(11, "3.0")).cookie(guest))
                .andExpect(status().isConflict())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("ALREADY_LOCKED"))
                .andExpect(jsonPath("$.club.myBallot.scores[0].score").value(8.0));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM fan_rating_ballots", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM fan_rating_scores WHERE score = 3.0", Integer.class));
    }

    @Test
    void newGuestWhoReadsTheMatchThenSendsTwoParallelLocksGetsExactlyOneBallot() throws Exception {
        Cookie guest = issuedGuestCookie();
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (String value : List.of("6.0", "9.0")) {
                results.add(pool.submit(() -> {
                    start.await();
                    return mvc.perform(ballot(MATCH, HOME, score(11, value)).cookie(guest)).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (var result : results) statuses.add(result.get(30, TimeUnit.SECONDS));
            statuses.sort(Integer::compare);
            assertEquals(List.of(201, 409), statuses);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM fan_rating_ballots", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM fan_rating_scores", Integer.class));
        // A retry after a lost response is the same browser, same key: still one ballot.
        mvc.perform(ballot(MATCH, HOME, score(11, "6.0")).cookie(guest))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_LOCKED"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM fan_rating_ballots", Integer.class));
    }

    // ---------- guest cookie ----------

    @Test
    void openMatchReadIssuesTheGuestCookieWithoutWritingTheDatabase() throws Exception {
        MvcResult result = mvc.perform(get(API + "/matches/" + MATCH)).andExpect(status().isOk()).andReturn();
        String setCookie = result.getResponse().getHeader("Set-Cookie");
        assertNotNull(setCookie);
        assertEquals(1, result.getResponse().getHeaders("Set-Cookie").size());
        assertTrue(setCookie.startsWith(GuestKeys.COOKIE + "="));
        assertTrue(setCookie.contains("HttpOnly"));
        assertTrue(setCookie.contains("SameSite=Lax"));
        assertTrue(setCookie.contains("Path=/"));
        assertTrue(setCookie.contains("Max-Age=31536000"));
        assertFalse(setCookie.contains("Secure"), "Secure only follows the prod session cookie setting");
        String value = setCookie.substring(GuestKeys.COOKIE.length() + 1, setCookie.indexOf(';'));
        assertEquals(43, value.length(), "256 random bits, base64url");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM fan_rating_ballots", Integer.class));

        // Second read with that cookie keeps it; a malformed cookie is replaced.
        mvc.perform(get(API + "/matches/" + MATCH).cookie(new Cookie(GuestKeys.COOKIE, value)))
                .andExpect(status().isOk()).andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(get(API + "/matches/" + MATCH).cookie(new Cookie(GuestKeys.COOKIE, "short")))
                .andExpect(header().string("Set-Cookie", containsString(GuestKeys.COOKIE + "=")));
    }

    @Test
    void noGuestCookieForAccountsOrMatchesThatAreNotOpen() throws Exception {
        mvc.perform(get(API + "/matches/" + MATCH).with(user("a@example.test").roles("USER")))
                .andExpect(status().isOk()).andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(get(API + "/matches/" + SCHEDULED))
                .andExpect(jsonPath("$.state").value("NOT_OPEN")).andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(get(API + "/matches/" + NO_MINUTES))
                .andExpect(jsonPath("$.state").value("NOT_OPEN")).andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(get(API + "/matches/999999"))
                .andExpect(status().isNotFound()).andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(get(API + "/rounds/16/gaps")).andExpect(header().doesNotExist("Set-Cookie"));
        time.set(CLOSES_AT);
        mvc.perform(get(API + "/matches/" + MATCH))
                .andExpect(jsonPath("$.state").value("CLOSED")).andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void guestPostWithoutAValidCookieIsRejectedAndCreatesNothing() throws Exception {
        mvc.perform(ballot(MATCH, HOME, score(11, "7.0")))
                .andExpect(status().isConflict())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(jsonPath("$.code").value("GUEST_COOKIE_REQUIRED"));
        mvc.perform(ballot(MATCH, HOME, score(11, "7.0")).cookie(new Cookie(GuestKeys.COOKIE, "not-a-valid-guest-value")))
                .andExpect(status().isConflict())
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(jsonPath("$.code").value("GUEST_COOKIE_REQUIRED"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM fan_rating_ballots", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM fan_rating_scores", Integer.class));
        // Accounts need no guest cookie.
        mvc.perform(ballot(MATCH, HOME, score(11, "7.0")).with(user("a@example.test").roles("USER")))
                .andExpect(status().isCreated()).andExpect(header().doesNotExist("Set-Cookie"));
    }

    // ---------- identity ----------

    @Test
    void guestsAreIndependentAndAGuestWhoSignsInCannotLockAgain() throws Exception {
        Cookie guestA = guest(3), guestB = guest(4);
        mvc.perform(ballot(MATCH, HOME, score(11, "8.0")).cookie(guestA)).andExpect(status().isCreated());
        mvc.perform(ballot(MATCH, HOME, score(11, "4.0")).cookie(guestB)).andExpect(status().isCreated());
        mvc.perform(get(API + "/matches/" + MATCH).cookie(guestB))
                .andExpect(jsonPath("$.clubs[0].myBallot.scores[0].score").value(4.0));

        // Guest A signs in: the ballot of that browser becomes the account's ballot.
        mvc.perform(get(API + "/matches/" + MATCH).cookie(guestA).with(user("a@example.test").roles("USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clubs[0].myBallot.scores[0].score").value(8.0));
        assertEquals(101L, jdbc.queryForObject(
                "SELECT account_id FROM fan_rating_ballots WHERE guest_key IS NOT NULL AND account_id IS NOT NULL", Long.class));
        mvc.perform(ballot(MATCH, HOME, score(11, "2.0")).cookie(guestA).with(user("a@example.test").roles("USER")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_LOCKED"));
        // Same account on another browser (no guest cookie) also sees the ballot and cannot lock again.
        mvc.perform(ballot(MATCH, HOME, score(11, "2.0")).with(user("a@example.test").roles("USER")))
                .andExpect(status().isConflict());
        // Signed out again on the first browser: still locked through the guest cookie.
        mvc.perform(ballot(MATCH, HOME, score(11, "2.0")).cookie(guestA)).andExpect(status().isConflict());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM fan_rating_ballots", Integer.class));
    }

    @Test
    void accountBallotWinsAndGuestBallotIsKeptSeparatelyWhenBothExist() throws Exception {
        mvc.perform(ballot(MATCH, HOME, score(11, "9.0")).with(user("b@example.test").roles("USER")))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Set-Cookie"));
        Cookie guestC = guest(5);
        mvc.perform(ballot(MATCH, HOME, score(11, "3.0")).cookie(guestC)).andExpect(status().isCreated());
        mvc.perform(get(API + "/matches/" + MATCH).cookie(guestC).with(user("b@example.test").roles("USER")))
                .andExpect(jsonPath("$.clubs[0].myBallot.scores[0].score").value(9.0));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM fan_rating_ballots", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM fan_rating_ballots WHERE account_id IS NULL", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM fan_rating_ballots WHERE account_id = 102 AND guest_key IS NULL", Integer.class));
    }

    @Test
    void clientCannotChooseTheAccount() throws Exception {
        mvc.perform(ballot(MATCH, HOME, "{\"accountId\":102,\"scores\":[{\"playerId\":11,\"score\":5}]}")
                        .with(user("a@example.test").roles("USER")))
                .andExpect(status().isCreated());
        assertEquals(101L, jdbc.queryForObject("SELECT account_id FROM fan_rating_ballots", Long.class));
    }

    // ---------- visibility and averages ----------

    @Test
    void fanScoresStayHiddenUntilThatClubIsLocked() throws Exception {
        for (int i = 0; i < 5; i++) {
            mvc.perform(ballot(MATCH, HOME, score(11, "7.0")).cookie(guest(10 + i))).andExpect(status().isCreated());
            mvc.perform(ballot(MATCH, AWAY, score(21, "6.0")).cookie(guest(10 + i))).andExpect(status().isCreated());
        }
        Cookie viewer = guest(20);
        mvc.perform(get(API + "/matches/" + MATCH).cookie(viewer))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.state").value("OPEN"))
                .andExpect(jsonPath("$.clubs[0].fan").value(nullValue()))
                .andExpect(jsonPath("$.clubs[1].fan").value(nullValue()))
                .andExpect(jsonPath("$.clubs[0].myBallot").value(nullValue()));
        mvc.perform(get(API + "/matches/" + MATCH)).andExpect(jsonPath("$.clubs[0].fan").value(nullValue()));
        mvc.perform(ballot(MATCH, HOME, score(11, "7.0")).cookie(viewer))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fan.players[0].playerId").value(11))
                .andExpect(jsonPath("$.fan.players[0].average").value(7.0));
        mvc.perform(get(API + "/matches/" + MATCH).cookie(viewer))
                .andExpect(jsonPath("$.clubs[0].fan.players[0].average").value(7.0))
                .andExpect(jsonPath("$.clubs[1].fan").value(nullValue()));
    }

    @Test
    void averageIsNullBelowFiveVotesAndExactFromTheFifth() throws Exception {
        String[] scores = {"6.0", "7.0", "8.0", "9.5"};
        for (int i = 0; i < scores.length; i++) {
            mvc.perform(ballot(MATCH, HOME, score(11, scores[i])).cookie(guest(30 + i))).andExpect(status().isCreated());
        }
        mvc.perform(get(API + "/matches/" + MATCH).cookie(guest(30)))
                .andExpect(jsonPath("$.clubs[0].fan.players[0].count").value(4))
                .andExpect(jsonPath("$.clubs[0].fan.players[0].average").value(nullValue()))
                .andExpect(jsonPath("$.clubs[0].fan.players[1].count").value(0));
        mvc.perform(ballot(MATCH, HOME, score(11, "10")).cookie(guest(34)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fan.players[0].count").value(5))
                .andExpect(jsonPath("$.fan.players[0].average").value(8.1)); // (6+7+8+9.5+10)/5
    }

    // ---------- open / close and eligibility ----------

    @Test
    void ratingOpensOnlyForFinishedMatchesWithMinutesAndClosesAfterTheWindow() throws Exception {
        mvc.perform(get(API + "/matches/" + SCHEDULED)).andExpect(jsonPath("$.state").value("NOT_OPEN"));
        mvc.perform(ballot(SCHEDULED, HOME, score(11, "7"))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_OPEN"));
        mvc.perform(get(API + "/matches/" + NO_MINUTES)).andExpect(jsonPath("$.state").value("NOT_OPEN"))
                .andExpect(jsonPath("$.clubs[0].playerIds", hasSize(0)));
        mvc.perform(get(API + "/matches/" + MATCH))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.state").value("OPEN"))
                .andExpect(jsonPath("$.closesAt").value("2026-12-27T16:30:00Z"));
        mvc.perform(ballot(MATCH, HOME, score(11, "7.0")).cookie(guest(40))).andExpect(status().isCreated());

        time.set(CLOSES_AT.minusSeconds(1));
        mvc.perform(get(API + "/matches/" + MATCH)).andExpect(jsonPath("$.state").value("OPEN"));
        time.set(CLOSES_AT);
        mvc.perform(get(API + "/matches/" + MATCH))
                .andExpect(jsonPath("$.state").value("CLOSED"))
                // After closing, fan scores are visible to everyone (here: count only, below minimum).
                .andExpect(jsonPath("$.clubs[0].fan.players[0].count").value(1))
                .andExpect(jsonPath("$.clubs[1].fan").value(org.hamcrest.Matchers.notNullValue()));
        mvc.perform(ballot(MATCH, HOME, score(11, "7.0")).cookie(guest(41))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CLOSED"));
    }

    @Test
    void onlyPlayersWithTenMinutesOfThatClubCanBeRated() throws Exception {
        mvc.perform(get(API + "/matches/" + MATCH))
                .andExpect(jsonPath("$.clubs[0].clubId").value(HOME))
                .andExpect(jsonPath("$.clubs[0].playerIds").value(org.hamcrest.Matchers.contains(11, 12, 13, 16)))
                .andExpect(jsonPath("$.clubs[1].playerIds").value(org.hamcrest.Matchers.contains(21, 22)));
        mvc.perform(ballot(MATCH, HOME, score(14, "7"))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PLAYER_NOT_ELIGIBLE"));
        mvc.perform(ballot(MATCH, HOME, score(15, "7"))).andExpect(jsonPath("$.code").value("PLAYER_NOT_ELIGIBLE"));
        mvc.perform(ballot(MATCH, HOME, score(21, "7"))).andExpect(jsonPath("$.code").value("PLAYER_NOT_ELIGIBLE"));
        mvc.perform(ballot(MATCH, OTHER, score(31, "7"))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CLUB_NOT_IN_FIXTURE"));
        mvc.perform(ballot(MATCH, HOME, "{\"scores\":[{\"playerId\":11,\"score\":7},{\"playerId\":11,\"score\":8}]}"))
                .andExpect(jsonPath("$.code").value("DUPLICATE_PLAYER"));
        mvc.perform(ballot(MATCH, HOME, "{\"scores\":[]}")).andExpect(jsonPath("$.code").value("EMPTY_BALLOT"));
        mvc.perform(ballot(MATCH, HOME, "not json")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FAN_RATING_INPUT"));
        mvc.perform(get(API + "/matches/999999")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FIXTURE_NOT_FOUND"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM fan_rating_ballots", Integer.class));
    }

    @Test
    void usesProvisionalFplMinutesUntilOfficialMinutesExist() throws Exception {
        mvc.perform(get(API + "/matches/" + PROVISIONAL))
                .andExpect(jsonPath("$.state").value("OPEN"))
                .andExpect(jsonPath("$.clubs[0].playerIds").value(org.hamcrest.Matchers.contains(21)))
                .andExpect(jsonPath("$.clubs[1].playerIds").value(org.hamcrest.Matchers.contains(31)));
        mvc.perform(ballot(PROVISIONAL, AWAY, score(21, "6.5")).cookie(guest(50))).andExpect(status().isCreated());

        // Official stats arrive: 21 actually played 9 minutes, 31 still 90.
        official(PROVISIONAL, 21, AWAY, "PLAYED", 9, null);
        official(PROVISIONAL, 31, OTHER, "PLAYED", 90, null);
        mvc.perform(get(API + "/matches/" + PROVISIONAL).cookie(guest(50)))
                .andExpect(jsonPath("$.clubs[0].playerIds", hasSize(0)))
                .andExpect(jsonPath("$.clubs[0].myBallot.scores[0].playerId").value(21))
                .andExpect(jsonPath("$.clubs[0].fan.players[0].count").value(1))
                .andExpect(jsonPath("$.clubs[1].playerIds").value(org.hamcrest.Matchers.contains(31)));
        mvc.perform(ballot(PROVISIONAL, AWAY, score(21, "6.5")).cookie(guest(51)))
                .andExpect(jsonPath("$.code").value("PLAYER_NOT_ELIGIBLE"));
    }

    // ---------- gaps ----------

    @Test
    void gapsArePublicAndTheSameForEveryCaller() throws Exception {
        for (int i = 0; i < 5; i++) {
            Cookie voter = guest(60 + i);
            // Player 16 gets only 4 votes (score 1 = gap -6): below the minimum, so never listed.
            String sixteen = i < 4 ? ",{\"playerId\":16,\"score\":1}" : "";
            mvc.perform(ballot(MATCH, HOME, "{\"scores\":[{\"playerId\":11,\"score\":5},{\"playerId\":12,\"score\":8},"
                    + "{\"playerId\":13,\"score\":8}" + sixteen + "]}").cookie(voter)).andExpect(status().isCreated());
            mvc.perform(ballot(MATCH, AWAY, "{\"scores\":[{\"playerId\":21,\"score\":6},{\"playerId\":22,\"score\":4}]}")
                    .cookie(voter)).andExpect(status().isCreated());
            // Player 21 of the provisional fixture: 5 votes but no official SofaScore rating, so never listed.
            mvc.perform(ballot(PROVISIONAL, AWAY, score(21, "1")).cookie(voter)).andExpect(status().isCreated());
        }
        String anonymous = mvc.perform(get(API + "/rounds/16/gaps"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.low", hasSize(3)))
                .andExpect(jsonPath("$.low[0].playerId").value(11))     // -2.00, name Alpha
                .andExpect(jsonPath("$.low[1].playerId").value(22))     // -2.00, name Bravo
                .andExpect(jsonPath("$.low[2].playerId").value(21))     // -1.50
                .andExpect(jsonPath("$.low[0].fan").value(5.0))
                .andExpect(jsonPath("$.low[0].sofascore").value(7.0))
                .andExpect(jsonPath("$.low[0].gap").value(-2.0))
                .andExpect(jsonPath("$.low[0].club").value("Home FC"))
                .andExpect(jsonPath("$.low[0].fixtureId").value(MATCH))
                .andExpect(jsonPath("$.low[0].count").value(5))
                .andExpect(jsonPath("$.high", hasSize(1)))              // 12: +2.00; 13 has gap 0 and is excluded
                .andExpect(jsonPath("$.high[0].playerId").value(12))
                .andExpect(jsonPath("$.high[0].gap").value(2.0))
                .andReturn().getResponse().getContentAsString();
        // Same list whether the caller locked these clubs, locked nothing, or is signed in; open or closed.
        assertEquals(anonymous, mvc.perform(get(API + "/rounds/16/gaps").cookie(guest(60))).andReturn().getResponse().getContentAsString());
        assertEquals(anonymous, mvc.perform(get(API + "/rounds/16/gaps").cookie(guest(99))).andReturn().getResponse().getContentAsString());
        assertEquals(anonymous, mvc.perform(get(API + "/rounds/16/gaps").with(user("a@example.test").roles("USER")))
                .andReturn().getResponse().getContentAsString());
        time.set(CLOSES_AT);
        assertEquals(anonymous, mvc.perform(get(API + "/rounds/16/gaps")).andReturn().getResponse().getContentAsString());
        // API 1 still hides fan scores from someone who has not locked.
        time.set(OPEN_TIME);
        mvc.perform(get(API + "/matches/" + MATCH)).andExpect(jsonPath("$.clubs[0].fan").value(nullValue()));
        mvc.perform(get(API + "/rounds/15/gaps")).andExpect(jsonPath("$.low", hasSize(0)));
        mvc.perform(get(API + "/rounds/0/gaps")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_GAMEWEEK"));
    }

    // ---------- HTTP guards ----------

    @Test
    void postWithoutCsrfIsRejected() throws Exception {
        mvc.perform(post(API + "/matches/" + MATCH + "/clubs/" + HOME + "/ballot")
                        .contentType(MediaType.APPLICATION_JSON).content(score(11, "7")))
                .andExpect(status().isForbidden());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM fan_rating_ballots", Integer.class));
    }

    @Test
    void postsAreRateLimitedPerIpWithRetryAfter() throws Exception {
        for (int i = 0; i < 30; i++) {
            mvc.perform(ballot(MATCH, HOME, "{\"scores\":[]}")).andExpect(status().isBadRequest());
        }
        mvc.perform(ballot(MATCH, HOME, score(11, "7")))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("FAN_RATING_RATE_LIMITED"));
        mvc.perform(ballot(MATCH, HOME, score(11, "7")).cookie(guest(90))
                        .with(request -> { request.setRemoteAddr("192.0.2.7"); return request; }))
                .andExpect(status().isCreated());
    }

    @Test
    void corsAllowsCredentialedPostFromTheFrontend() throws Exception {
        mvc.perform(options(API + "/matches/" + MATCH + "/clubs/" + HOME + "/ballot")
                        .header("Origin", "https://prismaxi.vercel.app")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type,x-csrf-token"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://prismaxi.vercel.app"))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"))
                .andExpect(header().string("Access-Control-Allow-Methods", containsString("POST")));
        mvc.perform(options(API + "/matches/" + MATCH + "/clubs/" + HOME + "/ballot")
                        .header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden());
    }

    @Test
    void logsNeverContainGuestCookiesOrKeys(CapturedOutput output) throws Exception {
        // Set explicitly: in a full test run the logging system may already be configured by another context.
        var logging = org.springframework.boot.logging.LoggingSystem.get(getClass().getClassLoader());
        for (String name : List.of("org.springframework.web", "com.premierhub")) {
            logging.setLogLevel(name, org.springframework.boot.logging.LogLevel.DEBUG);
        }
        try {
            assertGuestIdentifiersNotLogged(output);
        } finally {
            for (String name : List.of("org.springframework.web", "com.premierhub")) logging.setLogLevel(name, null);
        }
    }

    private void assertGuestIdentifiersNotLogged(CapturedOutput output) throws Exception {
        Cookie issued = issuedGuestCookie();
        String issuedValue = issued.getValue();
        mvc.perform(ballot(MATCH, HOME, score(11, "7")).cookie(issued)).andExpect(status().isCreated());
        Cookie known = guest(80);
        mvc.perform(ballot(MATCH, AWAY, score(21, "7")).cookie(known)).andExpect(status().isCreated());
        mvc.perform(get(API + "/matches/" + MATCH).cookie(known)).andExpect(status().isOk());
        mvc.perform(get(API + "/rounds/16/gaps").cookie(known)).andExpect(status().isOk());
        List<String> keys = jdbc.queryForList("SELECT guest_key FROM fan_rating_ballots", String.class);
        assertEquals(2, keys.size());
        String logs = output.getAll();
        assertTrue(logs.contains("/api/fan-ratings/"), "requests were logged at DEBUG, so the check is meaningful");
        assertFalse(logs.contains(issuedValue));
        assertFalse(logs.contains(known.getValue()));
        for (String key : keys) assertFalse(logs.contains(key));
    }

    // ---------- helpers ----------

    private MockHttpServletRequestBuilder ballot(int fixtureId, int clubId, String json) {
        return post(API + "/matches/" + fixtureId + "/clubs/" + clubId + "/ballot")
                .with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json);
    }

    /** A brand-new guest: the cookie set by reading the OPEN match. */
    private Cookie issuedGuestCookie() throws Exception {
        String setCookie = mvc.perform(get(API + "/matches/" + MATCH)).andExpect(status().isOk())
                .andReturn().getResponse().getHeader("Set-Cookie");
        assertNotNull(setCookie, "an OPEN match issues the guest cookie");
        return new Cookie(GuestKeys.COOKIE, setCookie.substring(GuestKeys.COOKIE.length() + 1, setCookie.indexOf(';')));
    }

    private static String score(int playerId, String score) {
        return "{\"scores\":[{\"playerId\":" + playerId + ",\"score\":" + score + "}]}";
    }

    /** A well-formed guest cookie (43 base64url characters) unique per n. */
    private static Cookie guest(int n) {
        String prefix = "guest" + n + "-";
        return new Cookie(GuestKeys.COOKIE, prefix + "A".repeat(43 - prefix.length()));
    }

    private void fixture(int id, int home, int away, String status, String date, String kickoff) {
        jdbc.update("""
                INSERT INTO fixtures (id, league_id, season_year, home_club_id, away_club_id, gameweek, match_date,
                    status, provider_status, payload_hash, synced_at)
                VALUES (?, 39, 2026, ?, ?, 16, CAST(? AS DATE), ?, 'FT', ?, CURRENT_TIMESTAMP)
                """, id, home, away, date, status, "0".repeat(64));
        jdbc.update("INSERT INTO football_data_fixtures VALUES (?, ?, ?, ?)", id + 90000, id, kickoff, status);
    }

    private void official(int fixture, int player, int club, String participation, Integer minutes, String rating) {
        jdbc.update("""
                INSERT INTO manual_fixture_player_stats (fixture_id, player_id, league_id, season_year, club_id,
                    participation_status, rating, minutes, goals, assists)
                VALUES (?, ?, 39, 2026, ?, ?, CAST(? AS DECIMAL(4,2)), ?, 0, 0)
                """, fixture, player, club, participation, rating, minutes);
    }

    private void provisional(int fixture, int player, int club, int minutes) {
        jdbc.update("""
                INSERT INTO fpl_provisional_player_stats (fixture_id, player_id, league_id, season_year, club_id,
                    minutes, goals, assists, yellow_cards, red_cards, fpl_status, fetched_at)
                VALUES (?, ?, 39, 2026, ?, ?, 0, 0, 0, 0, 'PROVISIONAL', CURRENT_TIMESTAMP)
                """, fixture, player, club, minutes);
    }
}
