package com.premierhub.sync;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * FootballDataSync writes only rows that changed. Runs the new code and a copy of the old one
 * (LegacyFootballDataWriter) on two H2 databases with the same batches and counts the SQL statements.
 */
class FootballDataSyncWriteTest {
    private static final int TEAMS = 20;
    private static final int FIXTURES = 380;

    private EmbeddedDatabase newDb;
    private EmbeddedDatabase oldDb;
    private StatementCounter newCounter;
    private StatementCounter oldCounter;
    private FootballDataSync sync;
    private LegacyFootballDataWriter legacy;
    private JdbcTemplate newJdbc;
    private JdbcTemplate oldJdbc;

    @BeforeEach
    void setUp() {
        newDb = new EmbeddedDatabaseBuilder().generateUniqueName(true).setType(EmbeddedDatabaseType.H2)
                .addScript("schema.sql").build();
        oldDb = new EmbeddedDatabaseBuilder().generateUniqueName(true).setType(EmbeddedDatabaseType.H2)
                .addScript("schema.sql").build();
        newCounter = new StatementCounter(newDb);
        oldCounter = new StatementCounter(oldDb);
        newJdbc = new JdbcTemplate(newCounter);
        oldJdbc = new JdbcTemplate(oldCounter);
        sync = new FootballDataSync(newJdbc, new TransactionTemplate(new DataSourceTransactionManager(newCounter)),
                null, event -> { });
        legacy = new LegacyFootballDataWriter(oldJdbc, new TransactionTemplate(new DataSourceTransactionManager(oldCounter)));
    }

    @AfterEach
    void tearDown() {
        newDb.shutdown();
        oldDb.shutdown();
    }

    @Test
    void secondRunWithTheSameDataWritesNothing() {
        Season season = new Season();
        sync.importBatch(season.batch());
        newCounter.reset();
        var result = sync.importBatch(season.batch());
        assertEquals(0, newCounter.writes, "no INSERT/UPDATE on an unchanged season");
        assertEquals(0, result.fixturesChanged());
        assertEquals(0, result.fixturesInserted());
        assertTrue(newCounter.statements <= 10, "a handful of reads: " + newCounter.statements);

        // Only the payload changes (e.g. the provider's lastUpdated): still nothing to write.
        season.payloadVersion++;
        newCounter.reset();
        sync.importBatch(season.batch());
        assertEquals(0, newCounter.writes);
    }

    @Test
    void oneScoreChangeWritesOnlyThatFixture() {
        Season season = new Season();
        sync.importBatch(season.batch());
        String hashBefore = newJdbc.queryForObject("SELECT payload_hash FROM fixtures WHERE id=?", String.class, season.internal(5));
        season.finish(5, 2, 1);
        season.payloadVersion++;
        newCounter.reset();
        var result = sync.importBatch(season.batch());
        assertEquals(1, result.fixturesChanged());
        assertEquals(List.of("UPDATE fixtures", "UPDATE football_data_fixtures"), newCounter.writtenTables(),
                "one fixture row and its mapping (provider status TIMED -> FINISHED)");
        assertEquals("FINISHED", newJdbc.queryForObject("SELECT status FROM fixtures WHERE id=?", String.class, season.internal(5)));
        assertTrue(!hashBefore.equals(newJdbc.queryForObject("SELECT payload_hash FROM fixtures WHERE id=?",
                String.class, season.internal(5))), "a written fixture refreshes its payload hash");
        assertEquals(64, hashBefore.length());
    }

    @Test
    void kickoffMoveNewFixtureStandingAndTeamNameAreEachWrittenOnce() {
        Season season = new Season();
        sync.importBatch(season.batch());

        season.kickoffs[7] = Instant.parse("2026-08-23T11:30:00Z"); // same date, other time: mapping row only
        newCounter.reset();
        var moved = sync.importBatch(season.batch());
        assertEquals(0, moved.fixturesChanged(), "a kickoff move is not a status/score change");
        assertEquals(List.of("UPDATE fixtures", "UPDATE football_data_fixtures"), newCounter.writtenTables());
        assertEquals("2026-08-23T11:30:00Z", newJdbc.queryForObject(
                "SELECT kickoff_utc FROM football_data_fixtures WHERE provider_id=?", String.class, season.providerFixture(7)));

        season.extraFixture = true;
        newCounter.reset();
        var added = sync.importBatch(season.batch());
        assertEquals(1, added.fixturesInserted());
        assertEquals(List.of("INSERT fixtures", "INSERT football_data_fixtures"), newCounter.writtenTables());

        season.points[3] = 3;
        newCounter.reset();
        sync.importBatch(season.batch());
        assertEquals(List.of("UPDATE standings"), newCounter.writtenTables());

        season.teamNames[4] = "Renamed FC";
        newCounter.reset();
        sync.importBatch(season.batch());
        assertEquals(List.of("UPDATE clubs"), newCounter.writtenTables());
        assertEquals("Renamed FC", newJdbc.queryForObject("SELECT name FROM clubs WHERE id=?", String.class,
                1_000_000_000 + season.providerTeam(4)));
    }

    @Test
    void finishedFixtureIsNeverRegressedAndARegressedReadWritesNothing() {
        Season season = new Season();
        season.finish(9, 3, 0);
        sync.importBatch(season.batch());
        season.statuses[9] = "TIMED";
        season.homeGoals[9] = null;
        season.awayGoals[9] = null;
        newCounter.reset();
        var result = sync.importBatch(season.batch());
        assertEquals(0, result.fixturesChanged());
        assertEquals(0, newCounter.writes);
        assertEquals("FINISHED", newJdbc.queryForObject("SELECT status FROM fixtures WHERE id=?", String.class, season.internal(9)));
        assertEquals(3, newJdbc.queryForObject("SELECT home_goals FROM fixtures WHERE id=?", Integer.class, season.internal(9)));
        assertEquals("FINISHED", newJdbc.queryForObject(
                "SELECT provider_status FROM football_data_fixtures WHERE provider_id=?", String.class, season.providerFixture(9)));

        // A kickoff move during the regressed read still follows, the provider status stays FINISHED.
        season.kickoffs[9] = season.kickoffs[9].plusSeconds(3600);
        newCounter.reset();
        sync.importBatch(season.batch());
        assertEquals(List.of("UPDATE fixtures", "UPDATE football_data_fixtures"), newCounter.writtenTables());
        assertEquals("FINISHED", newJdbc.queryForObject(
                "SELECT provider_status FROM football_data_fixtures WHERE provider_id=?", String.class, season.providerFixture(9)));
    }

    @Test
    void mappedFixtureOfAnotherSeasonAndIdCollisionsAreStillRefused() {
        Season season = new Season();
        sync.importBatch(season.batch());
        newJdbc.update("INSERT INTO seasons VALUES (39, 2025)");
        newJdbc.update("UPDATE fixtures SET season_year=2025 WHERE id=?", season.internal(0));
        assertThrows(IllegalStateException.class, () -> sync.importBatch(season.batch()));

        Season other = new Season();
        other.extraFixture = true;
        EmbeddedDatabase fresh = new EmbeddedDatabaseBuilder().generateUniqueName(true).setType(EmbeddedDatabaseType.H2)
                .addScript("schema.sql").build();
        try {
            JdbcTemplate jdbc = new JdbcTemplate(fresh);
            FootballDataSync freshSync = new FootballDataSync(jdbc,
                    new TransactionTemplate(new DataSourceTransactionManager(fresh)), null, event -> { });
            jdbc.update("INSERT INTO clubs (id, name) VALUES (?, 'Unrelated')", 1_000_000_000 + other.providerTeam(1));
            assertThrows(IllegalStateException.class, () -> freshSync.importBatch(other.batch()));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM football_data_teams", Integer.class),
                    "everything rolls back");
        } finally {
            fresh.shutdown();
        }
    }

    @Test
    void oldAndNewCodeLeaveIdenticalTablesOverTheSameSequence() {
        Season season = new Season();
        List<String> report = new ArrayList<>();
        List<Runnable> steps = List.of(
                () -> { },                                              // first import
                () -> { },                                              // same data again
                () -> season.payloadVersion++,                          // payload only
                () -> season.finish(0, 1, 1),                           // one result
                () -> { season.statuses[1] = "IN_PLAY"; season.homeGoals[1] = 0; season.awayGoals[1] = 0; },
                () -> season.kickoffs[2] = Instant.parse("2026-08-30T14:00:00Z"), // moved to another date
                () -> season.points[0] = 1,                             // standings
                () -> season.teamNames[2] = "New Name FC",              // team name
                () -> { season.statuses[0] = "SCHEDULED"; season.homeGoals[0] = null; season.awayGoals[0] = null; },
                () -> season.extraFixture = true                        // new fixture
        );
        String[] labels = {"first import", "same data", "payload only", "one result", "one match in play",
                "kickoff moved", "standings change", "team renamed", "regressed read", "fixture added"};
        for (int i = 0; i < steps.size(); i++) {
            steps.get(i).run();
            FootballDataBatch batch = season.batch();
            oldCounter.reset();
            newCounter.reset();
            legacy.write(batch);
            sync.importBatch(batch);
            report.add("%-18s old=%4d statements (%3d writes)  new=%4d statements (%3d writes)".formatted(labels[i],
                    oldCounter.statements, oldCounter.writes, newCounter.statements, newCounter.writes));
            assertSameTables("after step " + labels[i]);
        }
        report.forEach(System.out::println);
    }

    private void assertSameTables(String when) {
        for (String query : List.of(
                "SELECT * FROM seasons ORDER BY league_id, season_year",
                "SELECT id, name, city FROM clubs ORDER BY id",
                "SELECT * FROM season_clubs ORDER BY club_id",
                "SELECT * FROM football_data_teams ORDER BY provider_id",
                "SELECT id, league_id, season_year, home_club_id, away_club_id, gameweek, match_date, status, "
                        + "provider_status, home_goals, away_goals FROM fixtures ORDER BY id",
                "SELECT provider_id, fixture_id, kickoff_utc, provider_status FROM football_data_fixtures ORDER BY provider_id",
                "SELECT * FROM standings ORDER BY club_id")) {
            assertEquals(oldJdbc.queryForList(query), newJdbc.queryForList(query), when + ": " + query);
        }
    }

    /** One season of football-data input that a test can change step by step. */
    private static final class Season {
        final String[] teamNames = new String[TEAMS];
        final int[] points = new int[TEAMS];
        final Instant[] kickoffs = new Instant[FIXTURES];
        final String[] statuses = new String[FIXTURES];
        final Integer[] homeGoals = new Integer[FIXTURES];
        final Integer[] awayGoals = new Integer[FIXTURES];
        int payloadVersion = 1;
        boolean extraFixture;

        Season() {
            for (int i = 0; i < TEAMS; i++) teamNames[i] = "Test club " + i;
            for (int i = 0; i < FIXTURES; i++) {
                kickoffs[i] = Instant.parse("2026-08-22T14:00:00Z").plusSeconds(7L * 24 * 3600 * (i / 10));
                statuses[i] = "TIMED";
            }
        }

        int providerTeam(int index) { return 33 + index; }
        int providerFixture(int index) { return 1_208_021 + index; }
        int internal(int index) { return 1_000_000_000 + providerFixture(index); }

        void finish(int index, int home, int away) {
            statuses[index] = "FINISHED";
            homeGoals[index] = home;
            awayGoals[index] = away;
        }

        FootballDataBatch batch() {
            List<FootballDataBatch.Team> teams = new ArrayList<>();
            List<FootballDataBatch.Standing> standings = new ArrayList<>();
            for (int i = 0; i < TEAMS; i++) {
                teams.add(new FootballDataBatch.Team(providerTeam(i), teamNames[i]));
                int won = points[i] / 3;
                int drawn = points[i] % 3;
                standings.add(new FootballDataBatch.Standing(providerTeam(i), i + 1, won + drawn, won, drawn, 0,
                        won, 0, won, points[i]));
            }
            List<FootballDataBatch.Fixture> fixtures = new ArrayList<>();
            int count = extraFixture ? FIXTURES + 1 : FIXTURES;
            for (int i = 0; i < count; i++) {
                boolean extra = i == FIXTURES;
                String raw = extra ? "TIMED" : statuses[i];
                String status = switch (raw) {
                    case "SCHEDULED", "TIMED" -> "SCHEDULED";
                    case "IN_PLAY", "PAUSED" -> "LIVE";
                    default -> raw;
                };
                fixtures.add(new FootballDataBatch.Fixture(providerFixture(i), providerTeam(i % TEAMS),
                        providerTeam((i + 1) % TEAMS), extra ? 38 : i / 10 + 1,
                        extra ? Instant.parse("2027-05-30T15:00:00Z") : kickoffs[i], status, raw,
                        extra ? null : homeGoals[i], extra ? null : awayGoals[i],
                        "{\"id\":" + providerFixture(i) + ",\"lastUpdated\":" + payloadVersion + "}"));
            }
            return new FootballDataBatch(teams, fixtures, standings);
        }
    }

    /**
     * Counts statements sent to the database: each execute of a statement, and each row of a batch (the
     * production JDBC URL does not rewrite batches, so every batched row is still one statement on TiDB).
     */
    private static final class StatementCounter extends DelegatingDataSource {
        int statements;
        int writes;
        final List<String> written = new ArrayList<>();

        StatementCounter(DataSource target) {
            super(target);
        }

        void reset() {
            statements = 0;
            writes = 0;
            written.clear();
        }

        List<String> writtenTables() {
            return List.copyOf(written);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return wrapConnection(super.getConnection());
        }

        private Connection wrapConnection(Connection target) {
            return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        Object result = invoke(target, method, args);
                        if (method.getName().equals("prepareStatement") && args != null && args[0] instanceof String sql) {
                            return wrapStatement((java.sql.PreparedStatement) result, sql);
                        }
                        if (method.getName().equals("createStatement")) {
                            return wrapPlainStatement((java.sql.Statement) result);
                        }
                        return result;
                    });
        }

        private Object wrapStatement(java.sql.PreparedStatement target, String sql) {
            return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{java.sql.PreparedStatement.class},
                    (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "executeQuery", "executeUpdate", "execute" -> record(sql, 1);
                            case "executeBatch" -> {
                                Object result = invoke(target, method, args);
                                record(sql, ((int[]) result).length);
                                return result;
                            }
                            default -> { }
                        }
                        return invoke(target, method, args);
                    });
        }

        private Object wrapPlainStatement(java.sql.Statement target) {
            return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{java.sql.Statement.class},
                    (proxy, method, args) -> {
                        if (args != null && args.length > 0 && args[0] instanceof String sql
                                && method.getName().startsWith("execute")) {
                            record(sql, 1);
                        }
                        return invoke(target, method, args);
                    });
        }

        private void record(String sql, int rows) {
            statements += rows;
            String text = sql.strip().toUpperCase(Locale.ROOT);
            if (text.startsWith("INSERT") || text.startsWith("UPDATE") || text.startsWith("DELETE")) {
                writes += rows;
                String[] words = sql.strip().split("\\s+");
                String table = text.startsWith("INSERT") ? words[2] : words[1];
                for (int i = 0; i < rows; i++) written.add(words[0].toUpperCase(Locale.ROOT) + " " + table);
            }
        }

        private static Object invoke(Object target, java.lang.reflect.Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            }
        }
    }
}
