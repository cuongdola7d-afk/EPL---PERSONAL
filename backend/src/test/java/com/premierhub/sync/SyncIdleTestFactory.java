package com.premierhub.sync;

import com.premierhub.dbidle.MatchWindowSchedule;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Duration;

/** The real football-data auto-sync, with production intervals, for tests outside this package. */
public final class SyncIdleTestFactory {
    private SyncIdleTestFactory() { }

    public static FootballDataAutoSync autoSync(FootballDataSync sync, JdbcTemplate jdbc, MatchWindowSchedule schedule,
                                                Clock clock) {
        return new FootballDataAutoSync(sync, jdbc, schedule, clock, true, Duration.ofMinutes(10), Duration.ofMinutes(360),
                Duration.ofMinutes(15), Duration.ofMinutes(240), 10, 60);
    }
}
