package com.premierhub.dbidle;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

/** A fresh in-memory H2 database with the application schema, behind a {@link CountingDataSource}. */
public final class IdleTestDatabase {
    public final CountingDataSource dataSource;
    public final JdbcTemplate jdbc;

    public IdleTestDatabase() {
        DriverManagerDataSource h2 = new DriverManagerDataSource(
                "jdbc:h2:mem:dbidle-" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        ResourceDatabasePopulator schema = new ResourceDatabasePopulator();
        for (String file : new String[] {"schema.sql", "auth-schema.sql", "fantasy-gameweek-schema.sql",
                "fantasy-entry-schema.sql", "fantasy-result-schema.sql", "fan-rating-schema.sql", "push-schema.sql"}) {
            schema.addScript(new ClassPathResource(file));
        }
        schema.execute(h2);
        new JdbcTemplate(h2).update("INSERT INTO seasons VALUES (39, 2026)");
        new JdbcTemplate(h2).update("INSERT INTO clubs (id, name) VALUES (1, 'Home FC'), (2, 'Away FC')");
        dataSource = new CountingDataSource(h2);
        jdbc = new JdbcTemplate(dataSource);
    }

    /** A season 2026 fixture with its football-data kickoff time (written directly, not counted as a job's touch). */
    public void fixture(int id, Instant kickoff, String status) {
        jdbc.update("INSERT INTO fixtures (id, league_id, season_year, home_club_id, away_club_id, gameweek, match_date, "
                        + "status, provider_status, payload_hash, synced_at) VALUES (?, 39, 2026, 1, 2, 18, ?, ?, ?, ?, "
                        + "CURRENT_TIMESTAMP)", id, java.sql.Date.valueOf(kickoff.atOffset(ZoneOffset.UTC).toLocalDate()),
                status, status, "0".repeat(64));
        jdbc.update("INSERT INTO football_data_fixtures VALUES (?, ?, ?, ?)", id + 90000, id, kickoff.toString(), status);
    }
}
