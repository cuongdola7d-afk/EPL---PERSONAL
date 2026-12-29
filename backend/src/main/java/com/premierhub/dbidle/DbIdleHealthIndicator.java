package com.premierhub.dbidle;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.jdbc.health.DataSourceHealthIndicator;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.time.Duration;
import java.time.Instant;

/**
 * Database part of {@code /actuator/health} that does not wake the database on every call (Render and the uptime
 * monitor call it all day). Replaces Spring Boot's "db" indicator: Boot skips its own when a bean named
 * {@code dbHealthContributor} exists.
 *
 * <ul>
 *   <li>Until the database answered once: a real check on every call, DOWN while it fails, so a deploy with a
 *       wrong database configuration still fails Render's health check.</li>
 *   <li>After that: UP from memory. A real check runs again only in a match window or the hourly slot, at most
 *       once a minute; if it fails, only a warning is logged (Render must not restart the server because the
 *       database flickers).</li>
 *   <li>{@code premierhub.db-idle.enabled=false}: a real check on every call, as before.</li>
 * </ul>
 */
@Component("dbHealthContributor")
public class DbIdleHealthIndicator implements HealthIndicator {
    private static final Logger log = LoggerFactory.getLogger(DbIdleHealthIndicator.class);
    static final Duration RECHECK_INTERVAL = Duration.ofSeconds(60);

    private final HealthIndicator realCheck;
    private final MatchWindowSchedule schedule;
    private volatile boolean everUp;
    private volatile Instant lastCheckAt;

    @Autowired
    public DbIdleHealthIndicator(DataSource dataSource, MatchWindowSchedule schedule) {
        this(new DataSourceHealthIndicator(dataSource), schedule);
    }

    DbIdleHealthIndicator(HealthIndicator realCheck, MatchWindowSchedule schedule) {
        this.realCheck = realCheck;
        this.schedule = schedule;
    }

    @Override
    public Health health() {
        if (!schedule.enabled()) return realCheck.health();
        if (!everUp) {
            Health checked = realCheck.health();
            if (checked != null && Status.UP.equals(checked.getStatus())) {
                everUp = true;
                lastCheckAt = schedule.now();
                return checked;
            }
            return checked != null ? checked : Health.down().build();
        }
        Instant now = schedule.now();
        if (schedule.dbAllowed(now) && (lastCheckAt == null || !now.isBefore(lastCheckAt.plus(RECHECK_INTERVAL)))) {
            lastCheckAt = now;
            Health checked = realCheck.health();
            if (checked == null || !Status.UP.equals(checked.getStatus())) {
                log.warn("DB_HEALTH recheck failed (status {}); reporting UP, the database answered before",
                        checked == null ? "none" : checked.getStatus());
            }
        }
        return Health.up().build();
    }
}
