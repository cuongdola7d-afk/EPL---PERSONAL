package com.premierhub.sync;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;

/**
 * Test-only copy of FootballDataSync.write as it was before 31/12/2026 (about four statements per fixture on
 * every run). FootballDataSyncWriteTest runs it next to the new code on the same batches: the tables must end
 * up identical (apart from synced_at and payload_hash), and it gives the statement count before the change.
 */
final class LegacyFootballDataWriter {
    private static final int LEAGUE = 39;
    private static final int SEASON = 2026;
    private static final int ID_BASE = 1_000_000_000;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    LegacyFootballDataWriter(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    void write(FootballDataBatch batch) {
        transactions.executeWithoutResult(tx -> {
            guardSeason();
            jdbc.update("INSERT INTO seasons (league_id, season_year) SELECT ?, ? WHERE NOT EXISTS "
                    + "(SELECT 1 FROM seasons WHERE league_id=? AND season_year=?)", LEAGUE, SEASON, LEAGUE, SEASON);
            for (var team : batch.teams()) {
                int internal = ID_BASE + team.id();
                List<Integer> mapped = jdbc.queryForList(
                        "SELECT club_id FROM football_data_teams WHERE provider_id=?", Integer.class, team.id());
                if (mapped.isEmpty()) {
                    requireUnused("clubs", internal);
                    jdbc.update("INSERT INTO clubs (id, name, city) VALUES (?, ?, NULL)", internal, team.name());
                    jdbc.update("INSERT INTO football_data_teams (provider_id, club_id) VALUES (?, ?)", team.id(), internal);
                } else {
                    jdbc.update("UPDATE clubs SET name=? WHERE id=?", team.name(), internal);
                }
                jdbc.update("INSERT INTO season_clubs (league_id, season_year, club_id) SELECT ?, ?, ? "
                                + "WHERE NOT EXISTS (SELECT 1 FROM season_clubs WHERE league_id=? AND season_year=? AND club_id=?)",
                        LEAGUE, SEASON, internal, LEAGUE, SEASON, internal);
            }
            for (var fixture : batch.fixtures()) {
                int internal = ID_BASE + fixture.id();
                List<Integer> mapped = jdbc.queryForList(
                        "SELECT fixture_id FROM football_data_fixtures WHERE provider_id=?", Integer.class, fixture.id());
                Date date = Date.valueOf(fixture.kickoff().atOffset(ZoneOffset.UTC).toLocalDate());
                Timestamp now = Timestamp.from(Instant.now());
                if (mapped.isEmpty()) {
                    requireUnused("fixtures", internal);
                    jdbc.update("""
                            INSERT INTO fixtures (id, league_id, season_year, home_club_id, away_club_id,
                              gameweek, match_date, status, provider_status, home_goals, away_goals, payload_hash, synced_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """, internal, LEAGUE, SEASON, ID_BASE + fixture.home(), ID_BASE + fixture.away(),
                            fixture.round(), date, fixture.status(), fixture.status(), fixture.homeGoals(), fixture.awayGoals(),
                            hash(fixture.payload()), now);
                    jdbc.update("INSERT INTO football_data_fixtures (provider_id, fixture_id, kickoff_utc, provider_status) "
                            + "VALUES (?, ?, ?, ?)", fixture.id(), internal, fixture.kickoff().toString(), fixture.providerStatus());
                } else {
                    List<String[]> existingRows = jdbc.query("""
                            SELECT status, provider_status, home_goals, away_goals
                            FROM fixtures
                            WHERE id=? AND league_id=? AND season_year=?
                            """, (rs, rowNum) -> new String[]{rs.getString("status"), rs.getString("provider_status"),
                            rs.getString("home_goals"), rs.getString("away_goals")}, internal, LEAGUE, SEASON);
                    String[] existing = existingRows.getFirst();
                    boolean regressed = "FINISHED".equals(existing[0]) && !"FINISHED".equals(fixture.status());
                    jdbc.update("""
                            UPDATE fixtures SET home_club_id=?, away_club_id=?, gameweek=?, match_date=?, status=?,
                              provider_status=?, home_goals=?, away_goals=?, payload_hash=?, synced_at=?
                            WHERE id=? AND league_id=? AND season_year=?
                            """, ID_BASE + fixture.home(), ID_BASE + fixture.away(), fixture.round(), date,
                            regressed ? existing[0] : fixture.status(), regressed ? existing[1] : fixture.status(),
                            regressed ? toInt(existing[2]) : fixture.homeGoals(),
                            regressed ? toInt(existing[3]) : fixture.awayGoals(),
                            hash(fixture.payload()), now, internal, LEAGUE, SEASON);
                    if (regressed) {
                        jdbc.update("UPDATE football_data_fixtures SET kickoff_utc=? WHERE provider_id=?",
                                fixture.kickoff().toString(), fixture.id());
                    } else {
                        jdbc.update("UPDATE football_data_fixtures SET kickoff_utc=?, provider_status=? WHERE provider_id=?",
                                fixture.kickoff().toString(), fixture.providerStatus(), fixture.id());
                    }
                }
            }
            for (var row : batch.standings()) {
                int internal = ID_BASE + row.team();
                boolean exists = jdbc.queryForObject("SELECT COUNT(*) FROM standings WHERE league_id=? AND season_year=? AND club_id=?",
                        Integer.class, LEAGUE, SEASON, internal) != 0;
                if (exists) jdbc.update("""
                        UPDATE standings SET position=?, played=?, won=?, drawn=?, lost=?, goals_for=?,
                          goals_against=?, goal_difference=?, points=? WHERE league_id=? AND season_year=? AND club_id=?
                        """, row.position(), row.played(), row.won(), row.drawn(), row.lost(), row.goalsFor(), row.goalsAgainst(),
                        row.difference(), row.points(), LEAGUE, SEASON, internal);
                else jdbc.update("""
                        INSERT INTO standings (league_id, season_year, club_id, position, played, won, drawn, lost,
                          goals_for, goals_against, goal_difference, points) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, LEAGUE, SEASON, internal, row.position(), row.played(), row.won(), row.drawn(), row.lost(),
                        row.goalsFor(), row.goalsAgainst(), row.difference(), row.points());
            }
        });
    }

    private void guardSeason() {
        jdbc.queryForObject("SELECT COUNT(*) FROM season_clubs s LEFT JOIN football_data_teams m ON m.club_id=s.club_id "
                + "WHERE s.league_id=? AND s.season_year=? AND m.club_id IS NULL", Integer.class, LEAGUE, SEASON);
        jdbc.queryForObject("SELECT COUNT(*) FROM fixtures f LEFT JOIN football_data_fixtures m ON m.fixture_id=f.id "
                + "WHERE f.league_id=? AND f.season_year=? AND m.fixture_id IS NULL", Integer.class, LEAGUE, SEASON);
        jdbc.queryForObject("SELECT COUNT(*) FROM standings s LEFT JOIN football_data_teams m ON m.club_id=s.club_id "
                + "WHERE s.league_id=? AND s.season_year=? AND m.club_id IS NULL", Integer.class, LEAGUE, SEASON);
    }

    private void requireUnused(String table, int id) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE id=?", Integer.class, id) != 0) {
            throw new IllegalStateException("Internal ID collision in " + table + ": " + id);
        }
    }

    private static Integer toInt(String value) {
        return value == null ? null : Integer.valueOf(value);
    }

    private static String hash(String payload) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
