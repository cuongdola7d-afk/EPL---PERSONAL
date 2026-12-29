package com.premierhub.fpl;

import com.premierhub.dbidle.MatchWindowSchedule;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;

import static org.mockito.Mockito.mock;

/** The real provisional FPL sync with production settings (5 min, 72 h, 10 min checks) for tests elsewhere. */
public final class FplIdleTestFactory {
    private FplIdleTestFactory() { }

    public static FplProvisionalSync provisional(JdbcTemplate jdbc, TransactionTemplate transactions, FplSource source,
                                                 Clock clock, MatchWindowSchedule schedule) {
        return new FplProvisionalSync(jdbc, transactions, mock(FplCollectorService.class), mock(FplJsonParser.class),
                source, new FplMappingReader(), clock, true, Duration.ofMinutes(5), Duration.ofHours(72),
                Duration.ofHours(6), 10, 60, Duration.ofMinutes(10), schedule);
    }
}
