package com.premierhub.sync;

import com.premierhub.dbidle.MatchWindowSchedule;
import com.premierhub.live.LiveMatchState;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

/** The real football-data auto-sync, with production intervals, for tests outside this package. */
public final class SyncIdleTestFactory {
    private SyncIdleTestFactory() { }

    public static FootballDataAutoSync autoSync(FootballDataSync sync, JdbcTemplate jdbc, MatchWindowSchedule schedule,
                                                Clock clock) {
        return new FootballDataAutoSync(sync, jdbc, schedule, clock, true, Duration.ofMinutes(10), Duration.ofMinutes(360),
                Duration.ofMinutes(15), Duration.ofMinutes(240), 10, 60);
    }

    /** Same, reading live matches (minute-90 pace) from the given in-memory source. */
    public static FootballDataAutoSync autoSync(FootballDataSync sync, JdbcTemplate jdbc, MatchWindowSchedule schedule,
                                                Clock clock, Supplier<List<LiveMatchState>> liveMatches) {
        return new FootballDataAutoSync(sync, jdbc, schedule, clock, true, Duration.ofMinutes(10), Duration.ofMinutes(360),
                Duration.ofMinutes(15), Duration.ofMinutes(240), 10, 60, Duration.ofMinutes(3), Duration.ofMinutes(60),
                liveMatches);
    }
}
