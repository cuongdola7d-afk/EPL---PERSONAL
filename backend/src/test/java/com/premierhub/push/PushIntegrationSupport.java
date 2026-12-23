package com.premierhub.push;

import com.premierhub.accounts.AuthRateLimitSettings;
import com.premierhub.accounts.AuthRateLimiter;
import com.premierhub.accounts.AuthRateLimiterTestSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.Mockito.when;

/**
 * Shared H2 context for the push integration tests (one Spring context for all subclasses).
 * Background jobs are pushed one hour out, so tests drive the detector and sender directly.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:push-it;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.hikari.maximum-pool-size=4",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema.sql,classpath:auth-schema.sql,classpath:fantasy-gameweek-schema.sql,classpath:fantasy-entry-schema.sql,classpath:fantasy-result-schema.sql,classpath:fan-rating-schema.sql,classpath:push-schema.sql",
        "premierhub.push.enabled=true",
        "premierhub.push.dry-run=false",
        "premierhub.push.request-timeout=1s",
        "premierhub.push.detect-initial-delay-ms=3600000",
        "premierhub.push.send-initial-delay-ms=3600000",
        "premierhub.push.cleanup-cron=-",
        // Test-only keys, generated for this suite; never used anywhere else.
        "PREMIERHUB_PUSH_DEVICE_SECRET=ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100",
        "PREMIERHUB_PUSH_VAPID_PUBLIC_KEY=BDy_pO4nwWqtI5pLMijyEl0mj-CgvRiYodTpo1e9oYY31nOxQfnhWCLI_L2W__T7o-hTC3sihTVHt-pliqZe0eg",
        "PREMIERHUB_PUSH_VAPID_PRIVATE_KEY=4L2hFTR4wrj1x2jet6Wud4jbaiOOsW-0Sqpcgd11EJ0",
        "PREMIERHUB_PUSH_VAPID_SUBJECT=mailto:push-test@example.test",
        "premierhub.live.scores.enabled=false",
        "premierhub.fan-rating.enabled=false",
        "premierhub.grid.enabled=false",
        "premierhub.wordle.enabled=false",
        "premierhub.minigame.enabled=false",
        "premierhub.auth-proxy.enabled=false",
        "PREMIERHUB_GOOGLE_CLIENT_ID=",
        "PREMIERHUB_GOOGLE_CLIENT_SECRET=",
        "PREMIERHUB_CORS_ALLOWED_ORIGINS=https://prismaxi.vercel.app",
        "logging.level.root=WARN",
        "logging.level.com.premierhub.push=INFO",
        "debug=false"
})
@AutoConfigureMockMvc
@Import(PushIntegrationSupport.TestBeans.class)
abstract class PushIntegrationSupport {
    @TestConfiguration(proxyBeanMethods = false)
    static class TestBeans {
        @Bean AtomicLong pushLimiterTime() { return new AtomicLong(); }

        @Bean @Primary AuthRateLimiter pushTestLimiter(AuthRateLimitSettings settings, AtomicLong pushLimiterTime) {
            return AuthRateLimiterTestSupport.withTicker(settings, pushLimiterTime::get);
        }

        /** Production allowlist plus the local fake push server (http://127.0.0.1:port) for tests only. */
        @Bean @Primary PushEndpointPolicy loopbackPushPolicy() {
            return new PushEndpointPolicy() {
                @Override protected boolean allowed(URI uri) {
                    return super.allowed(uri) || ("http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost())
                            && uri.getPort() > 0 && uri.getRawUserInfo() == null);
                }
            };
        }
    }

    static final int HOME = 1, AWAY = 2, OTHER = 3, FOURTH = 4;
    static final int MATCH = 700, OTHER_MATCH = 701;
    /** 12:00 UTC = 19:00 Vietnam: outside the night window. */
    static final Instant KICKOFF = Instant.parse("2026-12-26T12:00:00Z");

    static FakePushServer server;
    static final KeyPair RECEIVER = WebPushCrypto.generateKeyPair();
    static final byte[] RECEIVER_PUBLIC = WebPushCrypto.encodePublic((ECPublicKey) RECEIVER.getPublic());
    static final byte[] AUTH = "0123456789abcdef".getBytes();

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PushEventDetector detector;
    @Autowired PushSender sender;
    @Autowired PushRepository repository;
    @Autowired AtomicLong pushLimiterTime;
    @MockitoBean(name = "pushClock") Clock clock;
    @MockitoBean PushRatingCheck ratings;
    final AtomicReference<Instant> time = new AtomicReference<>();

    @BeforeAll
    static void startServer() throws Exception { server = new FakePushServer(); }

    @AfterAll
    static void stopServer() { server.close(); }

    @BeforeEach
    void resetData() {
        pushLimiterTime.addAndGet(Duration.ofDays(1).toNanos()); // fresh rate-limit windows per test
        server.reset();
        for (String table : List.of("match_goal_events", "push_deliveries", "push_events", "push_match_states", "push_match_bells",
                "push_club_follows", "push_devices", "football_data_fixtures", "fixtures", "clubs", "seasons")) {
            jdbc.update("DELETE FROM " + table);
        }
        time.set(KICKOFF.minus(Duration.ofHours(2)));
        when(clock.instant()).thenAnswer(invocation -> time.get());
        when(ratings.open(org.mockito.ArgumentMatchers.anyInt())).thenReturn(false);
        jdbc.update("INSERT INTO seasons VALUES (39, 2026)");
        jdbc.update("INSERT INTO clubs (id, name) VALUES (1,'Manchester United FC'),(2,'Nottingham Forest FC'),"
                + "(3,'Arsenal FC'),(4,'Chelsea FC')");
        fixture(MATCH, HOME, AWAY, "SCHEDULED", "2026-12-26", "2026-12-26T12:00:00Z");
        fixture(OTHER_MATCH, OTHER, FOURTH, "SCHEDULED", "2026-12-26", "2026-12-26T14:30:00Z");
    }

    void fixture(int id, int home, int away, String status, String date, String kickoff) {
        jdbc.update("INSERT INTO fixtures (id, league_id, season_year, home_club_id, away_club_id, gameweek, match_date, "
                + "status, provider_status, payload_hash, synced_at) VALUES (?, 39, 2026, ?, ?, 18, CAST(? AS DATE), ?, "
                + "'NS', ?, CURRENT_TIMESTAMP)", id, home, away, date, status, "0".repeat(64));
        jdbc.update("INSERT INTO football_data_fixtures VALUES (?, ?, ?, ?)", id + 90000, id, kickoff, status);
    }

    void at(Instant instant) { time.set(instant); }

    Instant now() { return time.get(); }

    /** A device registered directly in the database (key material is shared, endpoints are unique). */
    long device(String name, String endpoint) {
        return device(name, endpoint, true, true, true, false);
    }

    long device(String name, String endpoint, boolean kickoff, boolean goals, boolean fullTime, boolean night) {
        long id = repository.insertDevice(PushService.sha256("cookie:" + name), new PushRepository.Subscription(endpoint,
                PushService.sha256(endpoint), WebPushCrypto.base64Url(RECEIVER_PUBLIC), WebPushCrypto.base64Url(AUTH)),
                now());
        repository.updatePreferences(id, kickoff, goals, fullTime, night, now());
        return id;
    }

    void follow(long deviceId, int clubId) { repository.insertFollow(deviceId, clubId, now()); }

    void bell(long deviceId, int fixtureId, boolean enabled) { repository.insertBell(deviceId, fixtureId, enabled, now()); }

    // ---- snapshots of MATCH ----

    MatchSnapshot scheduled(Instant kickoff, String dbStatus) {
        return new MatchSnapshot(MATCH, HOME, AWAY, "Manchester United FC", "Nottingham Forest FC", kickoff, dbStatus,
                null, null, null, null, null, null, null);
    }

    static final String HOME_SCORER = "Bruno Fernandes", AWAY_SCORER = "Morgan Gibbs-White";

    /**
     * Each call is a new FPL fetch: its fetch time is strictly later than the previous one. The goal list agrees
     * with the score (every home goal by Bruno Fernandes, every away goal by Morgan Gibbs-White), so a goal is
     * announced with its scorer at once.
     */
    MatchSnapshot live(Integer home, Integer away, int minute) {
        return new MatchSnapshot(MATCH, HOME, AWAY, "Manchester United FC", "Nottingham Forest FC", KICKOFF, "SCHEDULED",
                null, null, "LIVE", home, away, minute, nextFetch(), goals(home, away), List.of());
    }

    /** A fetch whose goal list does not have the scorers yet (FPL updates the score first). */
    MatchSnapshot liveWithoutScorers(Integer home, Integer away, int minute) {
        return new MatchSnapshot(MATCH, HOME, AWAY, "Manchester United FC", "Nottingham Forest FC", KICKOFF, "SCHEDULED",
                null, null, "LIVE", home, away, minute, nextFetch(), List.of(), List.of());
    }

    MatchSnapshot fullTime(int home, int away) {
        return new MatchSnapshot(MATCH, HOME, AWAY, "Manchester United FC", "Nottingham Forest FC", KICKOFF, "SCHEDULED",
                null, null, "FT", home, away, 90, nextFetch(), goals(home, away), List.of());
    }

    static List<com.premierhub.live.LiveMatchState.GoalEvent> goals(Integer home, Integer away) {
        List<com.premierhub.live.LiveMatchState.GoalEvent> goals = new java.util.ArrayList<>();
        for (int i = 0; home != null && i < home; i++) {
            goals.add(new com.premierhub.live.LiveMatchState.GoalEvent(11, 426, HOME_SCORER, "home", false, null));
        }
        for (int i = 0; away != null && i < away; i++) {
            goals.add(new com.premierhub.live.LiveMatchState.GoalEvent(22, 507, AWAY_SCORER, "away", false, null));
        }
        return goals;
    }

    private Instant lastFetch = Instant.EPOCH;

    private Instant nextFetch() {
        Instant candidate = now().minusSeconds(12);
        lastFetch = candidate.isAfter(lastFetch) ? candidate : lastFetch.plusMillis(1);
        return lastFetch;
    }

    int detect(MatchSnapshot snapshot) { return detector.process(List.of(snapshot), now()); }

    List<String> eventTypes() {
        return jdbc.queryForList("SELECT type FROM push_events ORDER BY id", String.class);
    }

    int deliveries(String type) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM push_deliveries d JOIN push_events e ON e.id = d.event_id "
                + "WHERE e.type = ?", Integer.class, type);
    }

    String deliveryStatus(long deviceId) {
        return jdbc.queryForObject("SELECT status FROM push_deliveries WHERE device_id = ? ORDER BY id DESC LIMIT 1",
                String.class, deviceId);
    }

    static ECPrivateKey receiverPrivate() { return (ECPrivateKey) RECEIVER.getPrivate(); }
}
