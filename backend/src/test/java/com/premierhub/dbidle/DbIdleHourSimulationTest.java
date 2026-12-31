package com.premierhub.dbidle;

import com.premierhub.accounts.AccountRepository;
import com.premierhub.dbidle.TestSchedules.MutableClock;
import com.premierhub.fantasy.FantasyAutomation;
import com.premierhub.fantasy.FantasyResultService;
import com.premierhub.fantasy.GameweekRepository;
import com.premierhub.fantasy.GameweekService;
import com.premierhub.fpl.FplIdleTestFactory;
import com.premierhub.fpl.FplProvisionalSync;
import com.premierhub.fpl.FplSource;
import com.premierhub.live.FplLiveClient;
import com.premierhub.live.LiveScoreService;
import com.premierhub.live.LiveStreamService;
import com.premierhub.push.PushIdleTestFactory;
import com.premierhub.push.PushIdleTestFactory.PushJobs;
import com.premierhub.sync.FootballDataAutoSync;
import com.premierhub.sync.FootballDataSync;
import com.premierhub.sync.SyncIdleTestFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.function.IntSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The most important check of the database-idle gate: one quiet hour (no match, no visitor) with every background
 * job ticking at its production pace and the health check polled every 30 seconds. Minutes 03..59 must not touch
 * the database at all, so TiDB can go to sleep.
 */
class DbIdleHourSimulationTest {
    /** The server starts at 01:50 UTC; the measured hours are 02:00-02:59 and 03:00-03:59. */
    private static final Instant START = Instant.parse("2026-12-29T01:50:00Z");
    private static final Instant MEASURE_FROM = Instant.parse("2026-12-29T02:00:00Z");
    private static final Instant MEASURE_TO = Instant.parse("2026-12-29T04:00:00Z");

    private record Job(String name, int everySeconds, Runnable tick) { }

    @Test
    void aQuietHourTouchesTheDatabaseOnlyInMinutes00To02() throws Exception {
        IdleTestDatabase db = new IdleTestDatabase();
        db.fixture(1, Instant.parse("2026-12-25T15:00:00Z"), "FINISHED"); // 4 days ago: nothing to do
        db.fixture(2, Instant.parse("2026-12-27T20:00:00Z"), "FINISHED"); // 30 h ago: provisional FPL checks hourly
        db.fixture(3, Instant.parse("2026-12-31T17:30:00Z"), "TIMED");    // in 2 days
        MutableClock clock = new MutableClock(START);
        TransactionTemplate transactions = new TransactionTemplate(new DataSourceTransactionManager(db.dataSource));

        MatchWindowSchedule schedule = new MatchWindowSchedule(db.jdbc, clock, true);
        schedule.afterSingletonsInstantiated();
        assertTrue(schedule.loaded());

        PushJobs push = PushIdleTestFactory.jobs(db.jdbc, transactions, clock, schedule);
        LiveScoreService live = new LiveScoreService(db.jdbc, mock(FplLiveClient.class), mock(LiveStreamService.class),
                new ObjectMapper(), clock, Map.of(), Map.of(), true, "", List.of(), schedule);
        FootballDataSync footballData = mock(FootballDataSync.class);
        when(footballData.sync()).thenAnswer(call -> {
            db.jdbc.queryForObject("SELECT 1", Integer.class); // stands for the real sync's writes
            return new FootballDataSync.Result(0, 0, 20, 380, 20);
        });
        FootballDataAutoSync football = SyncIdleTestFactory.autoSync(footballData, db.jdbc, schedule, clock,
                live::currentMatches);
        FplProvisionalSync fpl = FplIdleTestFactory.provisional(db.jdbc, transactions, mock(FplSource.class), clock,
                schedule);
        AccountRepository accounts = mock(AccountRepository.class);
        when(accounts.findByEmail(anyString())).thenAnswer(call -> {
            db.jdbc.queryForObject("SELECT 1", Integer.class); // the first read of every automation run
            return Optional.empty();
        });
        FantasyAutomation fantasy = new FantasyAutomation(mock(GameweekService.class), mock(GameweekRepository.class),
                mock(FantasyResultService.class), accounts, clock, true, true, 10, 60, 600_000L, schedule);
        DbIdleHealthIndicator health = new DbIdleHealthIndicator(db.dataSource, schedule);

        List<Job> jobs = List.of(
                new Job("push sender", 2, push.sender()::scheduledTick),
                new Job("push detector", 15, push.detector()::scheduledTick),
                new Job("live scores", 30, live::pollOnce),
                new Job("football-data", 60, football::scheduledTick),
                new Job("fpl provisional", 30, fpl::scheduledTick),
                new Job("fantasy automation", 30, fantasy::scheduledTick),
                new Job("schedule maintain", 30, schedule::maintain),
                new Job("health", 30, () -> assertEquals(Status.UP, health.health().getStatus())));

        int minutes = (int) ((MEASURE_TO.getEpochSecond() - MEASURE_FROM.getEpochSecond()) / 60);
        int[] perMinute = new int[minutes];
        int[][] perJobPerMinute = new int[jobs.size()][minutes];
        int startupTouches = 0;
        IntSupplier touches = db.dataSource::touches;
        long totalSeconds = MEASURE_TO.getEpochSecond() - START.getEpochSecond();
        for (long second = 0; second < totalSeconds; second++) {
            clock.set(START.plusSeconds(second));
            for (int j = 0; j < jobs.size(); j++) {
                Job job = jobs.get(j);
                if (second % job.everySeconds() != 0) continue;
                int before = touches.getAsInt();
                job.tick().run();
                int used = touches.getAsInt() - before;
                if (clock.instant().isBefore(MEASURE_FROM)) {
                    startupTouches += used;
                } else {
                    int minute = (int) ((clock.instant().getEpochSecond() - MEASURE_FROM.getEpochSecond()) / 60);
                    perMinute[minute] += used;
                    perJobPerMinute[j][minute] += used;
                }
            }
        }

        StringBuilder report = new StringBuilder("DB touches per minute (connections + statements), startup 01:50-01:59 = ")
                .append(startupTouches).append('\n');
        List<String> touchedQuietMinutes = new ArrayList<>();
        for (int m = 0; m < minutes; m++) {
            int hour = 2 + m / 60;
            int minuteOfHour = m % 60;
            if (perMinute[m] > 0 || minuteOfHour <= 3) {
                report.append(String.format("%02d:%02d  %3d", hour, minuteOfHour, perMinute[m]));
                for (int j = 0; j < jobs.size(); j++) {
                    if (perJobPerMinute[j][m] > 0) {
                        report.append("  ").append(jobs.get(j).name()).append('=').append(perJobPerMinute[j][m]);
                    }
                }
                report.append('\n');
            }
            if (minuteOfHour >= 3 && perMinute[m] > 0) {
                touchedQuietMinutes.add(String.format("%02d:%02d", hour, minuteOfHour));
            }
        }
        report.append(String.format("minutes 03-59 of both hours: %d touches%n", sumQuiet(perMinute)));
        System.out.print(report);

        assertTrue(touchedQuietMinutes.isEmpty(), "database touched outside the hourly slot at " + touchedQuietMinutes
                + "\n" + report);
        assertTrue(perMinute[0] + perMinute[1] + perMinute[2] > 0, "the hourly slot still does its work\n" + report);
        assertTrue(startupTouches > 0, "startup still checks everything once");
    }

    private static int sumQuiet(int[] perMinute) {
        int sum = 0;
        for (int m = 0; m < perMinute.length; m++) {
            if (m % 60 >= 3) sum += perMinute[m];
        }
        return sum;
    }

    /** The cron jobs that are not gated in code fire only inside the hourly slot. */
    @Test
    void cronJobsFireInsideTheHourlySlot() throws Exception {
        Properties properties = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            properties.load(in);
        }
        assertFiresInSlot(properties.getProperty("spring.session.jdbc.cleanup-cron"), ZoneOffset.UTC, 24);
        assertFiresInSlot(cronDefault(PushIdleTestFactory.schedulingClass()), ZoneId.of("Asia/Ho_Chi_Minh"), 1);
        assertFiresInSlot(cronDefault(com.premierhub.analytics.AnalyticsRetentionJob.class),
                ZoneId.of("Asia/Ho_Chi_Minh"), 1);
    }

    private static void assertFiresInSlot(String cron, ZoneId zone, int firesPerDay) {
        CronExpression expression = CronExpression.parse(cron);
        ZonedDateTime next = ZonedDateTime.of(2026, 12, 29, 0, 0, 0, 0, ZoneOffset.UTC).withZoneSameInstant(zone);
        ZonedDateTime end = next.plusDays(1);
        int fired = 0;
        while ((next = expression.next(next)) != null && next.isBefore(end)) {
            int utcMinute = next.withZoneSameInstant(ZoneOffset.UTC).getMinute();
            assertTrue(utcMinute <= 2, cron + " fires at UTC minute " + utcMinute);
            fired++;
        }
        assertEquals(firesPerDay, fired, cron);
    }

    /** The default cron of the class's {@code ...cron:<default>} placeholder, read from its compiled annotations. */
    private static String cronDefault(Class<?> type) throws Exception {
        String source = new String(type.getResourceAsStream(type.getSimpleName() + ".class").readAllBytes(),
                java.nio.charset.StandardCharsets.ISO_8859_1);
        java.util.regex.Matcher match = java.util.regex.Pattern.compile("cron:([0-9* ]+)\\}").matcher(source);
        assertTrue(match.find(), "no cron default in " + type.getSimpleName());
        return match.group(1);
    }
}
