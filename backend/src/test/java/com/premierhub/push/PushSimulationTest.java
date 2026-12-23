package com.premierhub.push;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import javax.sql.DataSource;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/**
 * One full match, kickoff to full time, read every 30 seconds like LiveScoreService, with 1,000 devices on H2
 * (pool size 4, as in production) and a local fake push server. Prints the measured numbers.
 */
class PushSimulationTest extends PushIntegrationSupport {
    private static final int DEVICES = 1_000;

    @Autowired DataSource dataSource;

    @Test
    void fullMatchWithOneThousandDevices() throws Exception {
        for (int i = 0; i < DEVICES; i++) {
            long id = device("sim" + i, server.endpoint("d" + i));
            if (i % 5 != 4) follow(id, i % 2 == 0 ? HOME : AWAY);   // 800 follow one club
            else { follow(id, HOME); follow(id, AWAY); }             // 200 follow both
        }

        HikariDataSource hikari = (HikariDataSource) dataSource;
        AtomicInteger peak = new AtomicInteger();
        AtomicBoolean sampling = new AtomicBoolean(true);
        Thread sampler = new Thread(() -> {
            while (sampling.get()) {
                var pool = hikari.getHikariPoolMXBean();
                if (pool != null) peak.accumulateAndGet(pool.getActiveConnections(), Math::max);
                Thread.onSpinWait();
            }
        });
        sampler.setDaemon(true);
        sampler.start();

        long goalSendMillis = -1;
        int goalPeak = 0;
        int ticks = 0;
        for (Instant t = KICKOFF.minus(Duration.ofMinutes(35)); t.isBefore(KICKOFF.plus(Duration.ofMinutes(115)));
             t = t.plusSeconds(30)) {
            at(t);
            long minute = Duration.between(KICKOFF, t).toMinutes();
            when(ratings.open(MATCH)).thenReturn(minute >= 108);
            MatchSnapshot read = read(t, minute);
            boolean firstGoal = minute == 24 && eventTypes().stream().noneMatch("GOAL"::equals);
            long started = System.nanoTime();
            peak.set(0);
            int created = detect(read);
            sender.drain(Duration.ofSeconds(60));
            if (firstGoal && created == 1) {
                goalSendMillis = (System.nanoTime() - started) / 1_000_000;
                goalPeak = peak.get();
            }
            ticks++;
        }
        sampling.set(false);
        sampler.join();

        assertEquals(List.of("KICKOFF", "GOAL", "GOAL_CANCELLED", "GOAL", "FULL_TIME"), eventTypes());
        assertEquals(5 * DEVICES, jdbc.queryForObject("SELECT COUNT(*) FROM push_deliveries", Integer.class));
        assertEquals(5 * DEVICES, jdbc.queryForObject("SELECT COUNT(*) FROM push_deliveries WHERE status = 'SENT'", Integer.class));
        assertEquals(5 * DEVICES, jdbc.queryForObject(
                "SELECT COUNT(*) FROM (SELECT DISTINCT event_id, device_id FROM push_deliveries) x", Integer.class));
        assertEquals(5 * DEVICES, server.totalHits(), "every device got each event exactly once");
        for (Map.Entry<String, AtomicInteger> entry : server.allHits().entrySet()) {
            assertEquals(5, entry.getValue().get(), entry.getKey());
        }
        assertEquals(DEVICES, server.allHits().size());
        assertTrue(goalSendMillis > 0);
        assertTrue(goalPeak <= 4);

        System.out.println("PUSH_SIMULATION devices=" + DEVICES + " ticks=" + ticks + " events=" + eventTypes().size()
                + " deliveries=" + 5 * DEVICES + " pushRequests=" + server.totalHits()
                + " firstGoalDetectToAllSentMs=" + goalSendMillis + " peakActiveDbConnectionsDuringGoal=" + goalPeak
                + " poolSize=" + hikari.getMaximumPoolSize());
    }

    /** Scripted reads: VAR cancels the first goal at 26', a null read at 40', the winner at 60', full time at 105'. */
    private MatchSnapshot read(Instant t, long minute) {
        if (minute < 0) return scheduled(KICKOFF, "SCHEDULED");
        int m = (int) Math.min(90, minute);
        if (minute >= 105) return fullTime(1, 0);
        if (minute == 40) return live(null, null, m);
        if (minute >= 60) return live(1, 0, m);
        if (minute == 24 || minute == 25) return live(1, 0, m);
        return live(0, 0, m);
    }
}
