package com.premierhub.service;

import com.premierhub.web.dto.PlayerResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Season rating fields of GET /api/players must follow the same rule as club statistics. */
class PlayerSeasonRatingQueryTest {
    private static final LocalDate AS_OF = LocalDate.of(2026, 10, 15);
    private EmbeddedDatabase database;
    private JdbcTemplate jdbc;
    private FootballQueries queries;
    private ClubStatisticsService clubStatistics;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder().generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2).addScript("schema.sql").build();
        jdbc = new JdbcTemplate(database);
        queries = new FootballQueries(jdbc, null, null);
        clubStatistics = new ClubStatisticsService(jdbc);
        jdbc.update("INSERT INTO seasons VALUES (39, 2026)");
        jdbc.update("INSERT INTO clubs (id, name) VALUES (1, 'One'), (2, 'Two')");
        jdbc.update("INSERT INTO players VALUES (10, 'Rated'), (11, 'Unrated'), (12, 'Transferred')");
        membership(10, 1, "2026-08-01", null);
        membership(11, 1, "2026-08-01", null);
        membership(12, 1, "2026-08-01", "2026-10-01");
        membership(12, 2, "2026-10-01", null);
        fixture(100, "2026-08-15", "FINISHED", 1, 2);
        fixture(101, "2026-09-15", "FINISHED", 2, 1);
        fixture(102, "2026-09-20", "SCHEDULED", 1, 2);
        fixture(103, "2026-10-02", "FINISHED", 1, 2);
        fixture(104, "2026-10-08", "FINISHED", 2, 1);
    }

    @AfterEach
    void close() { database.shutdown(); }

    @Test
    void averagesOnlyPlayedRatedMatchesAndSkipsNullRatings() {
        stats(100, 10, 1, "PLAYED", "8.00");
        stats(101, 10, 1, "PLAYED", "6.50");
        stats(103, 10, 1, "PLAYED", null);          // played but not rated: not a zero
        stats(104, 10, 1, "DID_NOT_PLAY", "0.00");  // bench row never counts
        stats(102, 10, 1, "PLAYED", "1.00");        // fixture not finished
        PlayerResponse rated = player(10);
        assertEquals(7.25, rated.averageRating(), 1e-9);
        assertEquals(2, rated.ratedAppearances());
        assertEquals(clubStatistics.statistics(1, 2026).players().stream()
                .filter(row -> row.playerId() == 10).findFirst().orElseThrow().averageRating(),
                rated.averageRating(), 1e-9);
    }

    @Test
    void playerWithoutRatingsReturnsNullAndZero() {
        stats(100, 11, 1, "PLAYED", null);
        stats(101, 11, 1, "DID_NOT_PLAY", null);
        PlayerResponse unrated = player(11);
        assertNull(unrated.averageRating());
        assertEquals(0, unrated.ratedAppearances());
        PlayerResponse noRows = player(10);
        assertNull(noRows.averageRating());
        assertEquals(0, noRows.ratedAppearances());
    }

    @Test
    void transferredPlayerCombinesRatingsFromEveryClub() {
        stats(100, 12, 1, "PLAYED", "8.00");
        stats(103, 12, 2, "PLAYED", "6.00");
        stats(104, 12, 2, "PLAYED", "7.00");
        PlayerResponse transferred = player(12);
        assertEquals(2, transferred.clubId());
        assertEquals(7.0, transferred.averageRating(), 1e-9);
        assertEquals(3, transferred.ratedAppearances());

        // Same total as weighting the two club statistics rows by rated appearances.
        var oldClub = clubRow(1, 12);
        var newClub = clubRow(2, 12);
        assertEquals(1, oldClub.ratedAppearances());
        assertEquals(2, newClub.ratedAppearances());
        double weighted = (oldClub.averageRating() * oldClub.ratedAppearances()
                + newClub.averageRating() * newClub.ratedAppearances())
                / (oldClub.ratedAppearances() + newClub.ratedAppearances());
        assertEquals(weighted, transferred.averageRating(), 1e-9);
    }

    @Test
    void legacySeasonHasNoRatings() {
        jdbc.update("INSERT INTO seasons VALUES (39, 2024)");
        jdbc.update("INSERT INTO player_season_stats (league_id,season_year,player_id,club_id) VALUES (39,2024,10,1)");
        List<PlayerResponse> legacy = queries.players(2024, null, null);
        assertEquals(1, legacy.size());
        assertNull(legacy.getFirst().averageRating());
        assertEquals(0, legacy.getFirst().ratedAppearances());
    }

    private PlayerResponse player(int id) {
        return queries.players(2026, null, null, AS_OF).stream()
                .filter(row -> row.id() == id).findFirst().orElseThrow();
    }

    private com.premierhub.web.dto.ClubStatisticsResponse.PlayerStatistics clubRow(int clubId, int playerId) {
        return clubStatistics.statistics(clubId, 2026).players().stream()
                .filter(row -> row.playerId() == playerId).findFirst().orElseThrow();
    }

    private void membership(int player, int club, String start, String end) {
        jdbc.update("""
                INSERT INTO player_season_stats (league_id,season_year,player_id,club_id)
                SELECT 39,2026,?,? WHERE NOT EXISTS (SELECT 1 FROM player_season_stats
                    WHERE league_id=39 AND season_year=2026 AND player_id=? AND club_id=?)
                """, player, club, player, club);
        jdbc.update("INSERT INTO manual_player_memberships VALUES (39,2026,?,?,CAST(? AS DATE),CAST(? AS DATE))",
                player, club, start, end);
    }

    private void fixture(int id, String date, String status, int home, int away) {
        jdbc.update("""
                INSERT INTO fixtures (id,league_id,season_year,home_club_id,away_club_id,gameweek,
                    match_date,status,provider_status,payload_hash,synced_at)
                VALUES (?,39,2026,?,?,1,CAST(? AS DATE),?,'FT',?,CURRENT_TIMESTAMP)
                """, id, home, away, date, status, "0".repeat(64));
    }

    private void stats(int fixture, int player, int club, String participation, String rating) {
        jdbc.update("""
                INSERT INTO manual_fixture_player_stats (fixture_id,player_id,league_id,season_year,club_id,
                    participation_status,rating,goals,assists)
                VALUES (?,?,39,2026,?,?,CAST(? AS DECIMAL(4,2)),0,0)
                """, fixture, player, club, participation, rating);
    }
}
