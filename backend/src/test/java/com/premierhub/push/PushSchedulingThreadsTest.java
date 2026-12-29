package com.premierhub.push;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.security.KeyPair;
import java.security.interfaces.ECPublicKey;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Push jobs run on their own threads: a push service that hangs must not hold up the other @Scheduled jobs
 * (live scores, SSE heartbeat...) nor the push detector. Real scheduling, short intervals, own H2 database.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:push-threads;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema.sql,classpath:auth-schema.sql,classpath:fantasy-gameweek-schema.sql,classpath:fantasy-entry-schema.sql,classpath:fantasy-result-schema.sql,classpath:fan-rating-schema.sql,classpath:push-schema.sql",
        "premierhub.push.enabled=true",
        "premierhub.push.dry-run=false",
        "premierhub.push.request-timeout=5s",
        "premierhub.push.detect-initial-delay-ms=0",
        "premierhub.push.detect-interval-ms=100",
        "premierhub.push.send-initial-delay-ms=0",
        "premierhub.push.send-interval-ms=100",
        "premierhub.push.cleanup-cron=-",
        // This test is about threads, not the database-idle gate: with the gate on and no match in the database the
        // detector would rightly not read at all. Gate off = the old pace (every tick), which is what is timed here.
        "premierhub.db-idle.enabled=false",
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
        "logging.level.root=WARN"
})
@Import(PushSchedulingThreadsTest.Beans.class)
class PushSchedulingThreadsTest {
    /** Stands for the existing jobs (live score poll, SSE heartbeat): a plain @Scheduled bean on Boot's scheduler. */
    static class OtherJob {
        final AtomicInteger runs = new AtomicInteger();
        final Set<String> threads = ConcurrentHashMap.newKeySet();

        @Scheduled(fixedDelay = 100)
        void run() {
            threads.add(Thread.currentThread().getName());
            runs.incrementAndGet();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Beans {
        @Bean OtherJob otherJob() { return new OtherJob(); }

        @Bean @Primary PushEndpointPolicy loopbackPushPolicy() {
            return new PushEndpointPolicy() {
                @Override protected boolean allowed(URI uri) {
                    return "http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost());
                }
            };
        }
    }

    static FakePushServer server;

    @Autowired OtherJob otherJob;
    @Autowired JdbcTemplate jdbc;
    @Autowired PushRepository repository;
    @Autowired PushEvents events;
    @MockitoBean PushMatchSource source;

    final AtomicInteger detectorRuns = new AtomicInteger();
    final Set<String> detectorThreads = ConcurrentHashMap.newKeySet();

    @BeforeAll
    static void startServer() throws Exception { server = new FakePushServer(); }

    @AfterAll
    static void stopServer() { server.close(); }

    @Test
    void aHangingPushServiceBlocksNeitherOtherJobsNorTheDetector() throws Exception {
        when(source.snapshots(any())).thenAnswer(invocation -> {
            detectorThreads.add(Thread.currentThread().getName());
            detectorRuns.incrementAndGet();
            return List.of();
        });
        server.behave("hang", new FakePushServer.Behaviour(201, null, 4_000, null));
        KeyPair receiver = WebPushCrypto.generateKeyPair();
        String endpoint = server.endpoint("hang");
        long device = repository.insertDevice(PushService.sha256("cookie:hang"), new PushRepository.Subscription(endpoint,
                PushService.sha256(endpoint), WebPushCrypto.base64Url(WebPushCrypto.encodePublic(
                (ECPublicKey) receiver.getPublic())), WebPushCrypto.base64Url("0123456789abcdef".getBytes())),
                Instant.now());
        events.createTest(device, Instant.now());

        long waitUntil = System.currentTimeMillis() + 5_000;
        while (server.hits("hang") == 0 && System.currentTimeMillis() < waitUntil) Thread.sleep(20);
        assertTrue(server.hits("hang") > 0, "the sender is now stuck on the hanging push service");

        int otherBefore = otherJob.runs.get(), detectorBefore = detectorRuns.get();
        Thread.sleep(1_500);
        int otherRuns = otherJob.runs.get() - otherBefore, detectorRunsDuring = detectorRuns.get() - detectorBefore;
        assertTrue(otherRuns >= 5, "other @Scheduled job keeps its pace while the sender hangs: " + otherRuns);
        assertTrue(detectorRunsDuring >= 5, "detector keeps its pace while the sender hangs: " + detectorRunsDuring);

        assertTrue(otherJob.threads.stream().allMatch(name -> name.startsWith("scheduling-")),
                "existing jobs stay on Boot's scheduler: " + otherJob.threads);
        assertTrue(detectorThreads.stream().allMatch(name -> name.startsWith("push-detector")),
                "detector runs on its own thread: " + detectorThreads);
        assertTrue(Thread.getAllStackTraces().keySet().stream().anyMatch(t -> t.getName().startsWith("push-sender")),
                "sender runs on its own thread");
    }
}
