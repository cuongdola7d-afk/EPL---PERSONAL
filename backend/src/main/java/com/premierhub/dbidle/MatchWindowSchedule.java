package com.premierhub.dbidle;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Season 2026 fixture times kept in memory, and the gate the background jobs ask before touching the database.
 *
 * <p>TiDB Cloud Starter charges for keeping the database awake: about five minutes after the last statement it
 * goes idle and costs nothing. Outside match hours the jobs therefore only use the database in a short slot each
 * hour (minutes 00 to 02 UTC); during match hours they keep their usual pace. Asking the gate never touches the
 * database: {@link #inMatchWindow} and {@link #inHourlySlot} only read memory.
 *
 * <p>{@code premierhub.db-idle.enabled=false} opens the gate for good and every job goes back to its old pace.
 */
@Component
public class MatchWindowSchedule implements SmartInitializingSingleton {
    private static final Logger log = LoggerFactory.getLogger(MatchWindowSchedule.class);
    /** Earliest database use before kickoff: covers the "Sắp đá" push (30 minutes) and the live poll. */
    public static final Duration LEAD_BEFORE_KICKOFF = Duration.ofMinutes(40);
    /** Normal end of a match window: full time, the full-time push (up to 15 minutes) and the first stats. */
    public static final Duration WINDOW_AFTER_KICKOFF = Duration.ofMinutes(210);
    /** A match not finished by then keeps the window open up to here, never longer (postponed or stuck status). */
    public static final Duration MAX_WINDOW_AFTER_KICKOFF = Duration.ofHours(6);
    /** Slot length: minutes 00, 01 and 02 of each hour (UTC). */
    public static final int SLOT_MINUTES = 3;
    static final Duration RELOAD_IN_WINDOW = Duration.ofMinutes(10);
    static final Duration RETRY_FIRST = Duration.ofSeconds(30);
    static final Duration RETRY_MAX = Duration.ofMinutes(10);
    private static final Set<String> CALLED_OFF = Set.of("POSTPONED", "CANCELLED", "SUSPENDED");
    private static final Set<String> FINISHED = Set.of("FINISHED", "AWARDED");
    private static final int LEAGUE = 39;
    private static final int SEASON = 2026;

    /** One season fixture as the gate sees it. {@code kickoff} is never null. */
    public record Fixture(int id, int gameweek, Instant kickoff, String status, String providerStatus) {
        public Fixture {
            status = normalize(status);
            providerStatus = normalize(providerStatus);
        }

        public boolean calledOff() {
            return CALLED_OFF.contains(status) || CALLED_OFF.contains(providerStatus);
        }

        public boolean finished() {
            return FINISHED.contains(status) || FINISHED.contains(providerStatus);
        }

        /** End of this match's window, or null when it opens none. */
        Instant windowEnd(Instant now) {
            if (calledOff()) return null;
            Instant normalEnd = kickoff.plus(WINDOW_AFTER_KICKOFF);
            if (finished() || !now.isAfter(normalEnd)) return normalEnd;
            return kickoff.plus(MAX_WINDOW_AFTER_KICKOFF); // still not finished after 3 h 30: at most 6 h
        }

        boolean windowContains(Instant now) {
            Instant end = windowEnd(now);
            return end != null && !now.isBefore(kickoff.minus(LEAD_BEFORE_KICKOFF)) && !now.isAfter(end);
        }
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final boolean enabled;

    /** null until the first successful load: the gate stays open then, it never means "no matches". */
    private volatile List<Fixture> fixtures;
    private volatile Instant lastLoadAt;
    private volatile Instant lastAttemptAt;
    private volatile int failures;
    private volatile long reloadedSlot = Long.MIN_VALUE;
    private volatile Boolean loggedOpen;

    public MatchWindowSchedule(JdbcTemplate jdbc, @Qualifier("dbIdleClock") Clock clock,
                               @Value("${premierhub.db-idle.enabled:true}") boolean enabled) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.enabled = enabled;
    }

    /** A gate that is always open and never loads anything: the old behaviour, for code built without Spring. */
    public static MatchWindowSchedule alwaysOpen() {
        return new MatchWindowSchedule(null, Clock.systemUTC(), false);
    }

    public boolean enabled() {
        return enabled;
    }

    public Instant now() {
        return clock.instant();
    }

    /** True once the schedule has been read at least once. */
    public boolean loaded() {
        return fixtures != null;
    }

    /** The fixtures last read, or an empty list before the first load. Never touches the database. */
    public List<Fixture> fixtures() {
        List<Fixture> current = fixtures;
        return current == null ? List.of() : current;
    }

    /**
     * True when a match window contains {@code now}: from kickoff - 40 minutes to kickoff + 3 h 30 (up to + 6 h
     * while the match is not finished). Postponed, cancelled and suspended matches open none. Also true when the
     * gate is off, and before the first successful load.
     */
    public boolean inMatchWindow(Instant now) {
        if (!enabled) return true;
        List<Fixture> current = fixtures;
        if (current == null) return true;
        for (Fixture fixture : current) {
            if (fixture.windowContains(now)) return true;
        }
        return false;
    }

    /** Minutes 00 to 02 (UTC) of every hour; always true when the gate is off. */
    public boolean inHourlySlot(Instant now) {
        return !enabled || now.atOffset(ZoneOffset.UTC).getMinute() < SLOT_MINUTES;
    }

    /** May a job use the database now: in a match window or in the hourly slot. */
    public boolean dbAllowed(Instant now) {
        return inMatchWindow(now) || inHourlySlot(now);
    }

    /** The hourly slot {@code now} belongs to (hours since the epoch), for "already ran in this slot". */
    public static long slotOf(Instant now) {
        return Math.floorDiv(now.getEpochSecond(), 3600L);
    }

    /**
     * True when a match that was not called off kicked off in {@code [from, to]}. True when the gate is off or not
     * loaded yet, so callers fall back to asking the database.
     */
    public boolean kickoffBetween(Instant from, Instant to) {
        if (!enabled) return true;
        List<Fixture> current = fixtures;
        if (current == null) return true;
        for (Fixture fixture : current) {
            if (!fixture.calledOff() && !fixture.kickoff().isBefore(from) && !fixture.kickoff().isAfter(to)) return true;
        }
        return false;
    }

    // ---- loading (the only database use of this class) ----

    @Override
    public void afterSingletonsInstantiated() {
        // Before the scheduled jobs start: a restart in the middle of a match finds the window open at once.
        if (!enabled) {
            log.info("DB_WINDOW state=OPEN next=- (premierhub.db-idle.enabled=false)");
            return;
        }
        reload();
        logStateChange(clock.instant());
    }

    /** Reads the season schedule. On failure the previous copy is kept and a warning is logged. */
    public boolean reload() {
        if (jdbc == null) return false;
        Instant now = clock.instant();
        lastAttemptAt = now;
        try {
            List<Fixture> loaded = new ArrayList<>();
            jdbc.query("""
                    SELECT f.id, f.gameweek, f.status, d.provider_status, d.kickoff_utc
                    FROM fixtures f
                    JOIN football_data_fixtures d ON d.fixture_id = f.id
                    WHERE f.league_id = ? AND f.season_year = ?
                    """, rs -> {
                Instant kickoff = parse(rs.getString(5));
                if (kickoff != null) {
                    loaded.add(new Fixture(rs.getInt(1), rs.getInt(2), kickoff, rs.getString(3), rs.getString(4)));
                }
            }, LEAGUE, SEASON);
            fixtures = List.copyOf(loaded);
            lastLoadAt = now;
            failures = 0;
            return true;
        } catch (RuntimeException failure) {
            failures++;
            log.warn("DB_WINDOW schedule load failed (attempt {}), keeping the {} copy: {}", failures,
                    fixtures == null ? "missing" : "previous", failure.getClass().getSimpleName());
            return false;
        }
    }

    /** Tests only: sets the in-memory copy without a database. */
    void useFixtures(List<Fixture> replacement) {
        fixtures = List.copyOf(replacement);
        lastLoadAt = clock.instant();
    }

    /** A football-data sync committed new fixture data: read the times again. */
    @EventListener
    public void onFixturesSynced(FixturesSyncedEvent event) {
        if (!enabled) return;
        reload();
        logStateChange(clock.instant());
    }

    /**
     * Keeps the copy fresh: every 10 minutes during match hours, once in each hourly slot otherwise, and with
     * growing pauses while it was never loaded. Runs often; most runs only read memory.
     */
    @Scheduled(fixedDelayString = "${premierhub.db-idle.tick-ms:30000}",
               initialDelayString = "${premierhub.db-idle.tick-ms:30000}")
    public void maintain() {
        if (!enabled) return;
        Instant now = clock.instant();
        if (fixtures == null) {
            if (lastAttemptAt == null || !now.isBefore(lastAttemptAt.plus(retryDelay(failures)))) reload();
        } else if (inMatchWindow(now)) {
            if (lastLoadAt == null || !now.isBefore(lastLoadAt.plus(RELOAD_IN_WINDOW))) reload();
        } else if (inHourlySlot(now) && reloadedSlot != slotOf(now)) {
            reloadedSlot = slotOf(now);
            reload();
        }
        logStateChange(now);
    }

    static Duration retryDelay(int failures) {
        if (failures <= 0) return Duration.ZERO;
        Duration delay = RETRY_FIRST.multipliedBy(1L << Math.min(10, failures - 1));
        return delay.compareTo(RETRY_MAX) > 0 ? RETRY_MAX : delay;
    }

    /** Next window start after {@code now}, if any: for the log line only. */
    Optional<Instant> nextWindowStart(Instant now) {
        Instant best = null;
        for (Fixture fixture : fixtures()) {
            if (fixture.calledOff()) continue;
            Instant start = fixture.kickoff().minus(LEAD_BEFORE_KICKOFF);
            if (start.isAfter(now) && (best == null || start.isBefore(best))) best = start;
        }
        return Optional.ofNullable(best);
    }

    /** End of the window that contains {@code now} (the latest one when windows overlap). */
    Optional<Instant> currentWindowEnd(Instant now) {
        Instant best = null;
        for (Fixture fixture : fixtures()) {
            if (!fixture.windowContains(now)) continue;
            Instant end = fixture.windowEnd(now);
            if (best == null || end.isAfter(best)) best = end;
        }
        return Optional.ofNullable(best);
    }

    private void logStateChange(Instant now) {
        boolean open = inMatchWindow(now);
        if (loggedOpen != null && loggedOpen == open) return;
        loggedOpen = open;
        String next = open
                ? currentWindowEnd(now).map(Instant::toString).orElse(loaded() ? "-" : "schedule-not-loaded")
                : nextWindowStart(now).map(Instant::toString).orElse("none");
        log.info("DB_WINDOW state={} next={}", open ? "OPEN" : "IDLE", next);
    }

    private static Instant parse(String kickoff) {
        if (kickoff == null || kickoff.isBlank()) return null;
        try {
            return Instant.parse(kickoff.strip());
        } catch (DateTimeParseException invalid) {
            return null;
        }
    }

    private static String normalize(String status) {
        return status == null ? "" : status.strip().toUpperCase(Locale.ROOT);
    }
}
