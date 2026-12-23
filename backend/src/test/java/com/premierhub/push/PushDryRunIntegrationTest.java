package com.premierhub.push;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/** Dry run (the default once enabled): events and deliveries are stored and logged, nothing is sent. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:push-dry;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema.sql,classpath:auth-schema.sql,classpath:fantasy-gameweek-schema.sql,classpath:fantasy-entry-schema.sql,classpath:fantasy-result-schema.sql,classpath:fan-rating-schema.sql,classpath:push-schema.sql",
        "premierhub.push.enabled=true",
        "premierhub.push.detect-initial-delay-ms=3600000",
        "premierhub.push.send-initial-delay-ms=3600000",
        "premierhub.push.cleanup-cron=-",
        "PREMIERHUB_PUSH_DEVICE_SECRET=ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100",
        "PREMIERHUB_PUSH_VAPID_PUBLIC_KEY=BDy_pO4nwWqtI5pLMijyEl0mj-CgvRiYodTpo1e9oYY31nOxQfnhWCLI_L2W__T7o-hTC3sihTVHt-pliqZe0eg",
        "PREMIERHUB_PUSH_VAPID_PRIVATE_KEY=4L2hFTR4wrj1x2jet6Wud4jbaiOOsW-0Sqpcgd11EJ0",
        "PREMIERHUB_PUSH_VAPID_SUBJECT=mailto:push-test@example.test",
        "premierhub.live.scores.enabled=false",
        "premierhub.grid.enabled=false",
        "premierhub.wordle.enabled=false",
        "premierhub.minigame.enabled=false",
        "premierhub.auth-proxy.enabled=false",
        "PREMIERHUB_GOOGLE_CLIENT_ID=",
        "PREMIERHUB_GOOGLE_CLIENT_SECRET=",
        "logging.level.root=WARN",
        "logging.level.com.premierhub.push=INFO"
})
@ExtendWith(OutputCaptureExtension.class)
class PushDryRunIntegrationTest {
    private static FakePushServer server;

    @Autowired JdbcTemplate jdbc;
    @Autowired PushSettings settings;
    @Autowired PushEventDetector detector;
    @Autowired PushSender sender;
    @Autowired PushRepository repository;
    @MockitoBean(name = "pushClock") Clock clock;
    @MockitoBean PushRatingCheck ratings;
    @MockitoBean PushEndpointPolicy policy;

    @BeforeAll static void start() throws Exception { server = new FakePushServer(); }

    @AfterAll static void stop() { server.close(); }

    @Test
    void detectsAndLogsButSendsNothing(CapturedOutput output) {
        assertTrue(settings.dryRun(), "dry run is the default");
        Instant now = Instant.parse("2026-12-26T12:25:00Z");
        when(clock.instant()).thenReturn(now);
        when(policy.parse(org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(invocation -> java.util.Optional.of(URI.create(invocation.getArgument(0))));
        jdbc.update("INSERT INTO seasons VALUES (39, 2026)");
        jdbc.update("INSERT INTO clubs (id, name) VALUES (1,'Manchester United FC'),(2,'Nottingham Forest FC')");
        jdbc.update("INSERT INTO fixtures (id, league_id, season_year, home_club_id, away_club_id, gameweek, match_date, "
                + "status, provider_status, payload_hash, synced_at) VALUES (700, 39, 2026, 1, 2, 18, DATE '2026-12-26', "
                + "'SCHEDULED', 'NS', ?, CURRENT_TIMESTAMP)", "0".repeat(64));
        String endpoint = server.endpoint("dry");
        long device = repository.insertDevice("a".repeat(64), new PushRepository.Subscription(endpoint,
                PushService.sha256(endpoint), WebPushCrypto.base64Url(PushIntegrationSupport.RECEIVER_PUBLIC),
                WebPushCrypto.base64Url(PushIntegrationSupport.AUTH)), now);
        repository.insertFollow(device, 1, now);

        MatchSnapshot first = new MatchSnapshot(700, 1, 2, "Manchester United FC", "Nottingham Forest FC",
                Instant.parse("2026-12-26T12:00:00Z"), "SCHEDULED", null, null, "LIVE", 0, 0, 23, now.minusSeconds(8));
        MatchSnapshot goal = new MatchSnapshot(700, 1, 2, "Manchester United FC", "Nottingham Forest FC",
                Instant.parse("2026-12-26T12:00:00Z"), "SCHEDULED", null, null, "LIVE", 1, 0, 24, now.minusSeconds(8));
        detector.process(List.of(first), now);
        assertEquals(1, detector.process(List.of(goal), now));
        assertTrue(output.getOut().contains("PUSH_EVENT type=GOAL fixture=700 score=1-0 minute=24 delayMs=8000 recipients=1"),
                output.getOut());

        assertEquals(1, sender.drain(Duration.ofSeconds(5)));
        assertEquals("DRY_RUN", jdbc.queryForObject("SELECT status FROM push_deliveries", String.class));
        assertEquals(0, server.totalHits(), "nothing leaves the server in dry run");
    }
}
