package com.premierhub.service;

import com.premierhub.repository.TeamOfWeekRepository;
import com.premierhub.web.error.InvalidFilterException;
import java.math.BigDecimal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import static org.junit.jupiter.api.Assertions.*;

class TeamOfWeekServiceTest {
    private EmbeddedDatabase database;
    private JdbcTemplate jdbc;
    private TeamOfWeekService service;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder().generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2).addScript("schema.sql").build();
        jdbc = new JdbcTemplate(database);
        service = new TeamOfWeekService(new TeamOfWeekRepository(jdbc));
        jdbc.update("INSERT INTO seasons VALUES (39,2026),(39,2024)");
        jdbc.update("INSERT INTO clubs (id,name) VALUES (1,'Historical club'),(2,'Current club')");
        fixture(100, 1, 2026, "FINISHED");
        fixture(101, 2, 2026, "FINISHED");
        fixture(102, 1, 2024, "FINISHED");
        fixture(103, 1, 2026, "LIVE");
        for (int slot = 0; slot < 11; slot++) {
            int id = slot + 1;
            player(id, TeamOfWeekOptimizer.permission(TeamOfWeekOptimizer.SLOTS.get(slot)));
            stats(id, 100, 2026, "PLAYED", "8.00");
        }
        // Rated but no eligible positions, unrated PLAYED, and a rated DNP.
        player(20, null); stats(20, 100, 2026, "PLAYED", "10.00");
        player(21, "GK"); stats(21, 100, 2026, "PLAYED", null);
        player(22, "GK"); stats(22, 100, 2026, "DID_NOT_PLAY", "10.00");
        player(23, "GK"); stats(23, 101, 2026, "PLAYED", "10.00");
        player(24, "GK"); stats(24, 102, 2024, "PLAYED", "10.00");
        // PLAYED counts regardless of fixture status; both exclusion reasons remain visible.
        player(25, null); stats(25, 103, 2026, "PLAYED", null);
        jdbc.update("INSERT INTO player_season_stats (league_id,season_year,player_id,club_id) VALUES (39,2026,1,1),(39,2026,1,2)");
        jdbc.update("INSERT INTO manual_player_memberships VALUES (39,2026,1,1,DATE '2026-08-01',DATE '2026-08-30'),(39,2026,1,2,DATE '2026-08-30',NULL)");
    }

    @AfterEach
    void close() { database.shutdown(); }

    @Test
    void readsOnlyPlayedRatedRightWeekAndKeepsHistoricalClubWithoutCurrentRosterOrOvr() {
        var team = service.team(1);
        assertEquals("COMPLETE", team.status());
        assertEquals(new BigDecimal("88.00"), team.totalRating());
        assertEquals(14, team.playedCount());
        assertEquals(12, team.ratedCount());
        assertEquals(11, team.candidateCount());
        assertEquals(2, team.excludedMissingPositions());
        assertEquals(2, team.excludedNullRatings());
        assertEquals(1, team.completedFixtures());
        assertEquals(1, team.recordedFixtures());
        assertEquals("Historical club", team.picks().getFirst().player().club());
        assertEquals(1, team.picks().getFirst().player().playerId());
        assertEquals(11, team.picks().stream().map(pick -> pick.player().playerId()).distinct().count());
    }

    @Test
    void insufficientPositionsReturnUnfilledSlotsAndNoFullTeamTotal() {
        jdbc.update("DELETE FROM player_eligible_positions WHERE player_id=11");
        var team = service.team(1);
        assertEquals("INSUFFICIENT_DATA", team.status());
        assertNull(team.totalRating());
        assertEquals(java.util.List.of("RW"), team.missingSlots());
        assertNull(team.picks().getLast().player());
        assertEquals(3, team.excludedMissingPositions());
        assertThrows(InvalidFilterException.class, () -> service.team(0));
        assertThrows(InvalidFilterException.class, () -> service.team(39));
        var empty = service.team(5);
        assertEquals("INSUFFICIENT_DATA", empty.status());
        assertEquals(TeamOfWeekOptimizer.SLOTS, empty.missingSlots());
        assertNull(empty.totalRating());
    }

    @Test
    void laterRoundsReadFreshStatisticsAfterImportWithoutChangingEarlierTeams() {
        var earlier = service.team(1);
        assertEquals("INSUFFICIENT_DATA", service.team(6).status());
        fixture(106, 6, 2026, "FINISHED");
        for (int id = 1; id <= 11; id++) stats(id, 106, 2026, "PLAYED", "9.00");
        var latest = service.team(6);
        assertEquals("COMPLETE", latest.status());
        assertEquals(new BigDecimal("99.00"), latest.totalRating());
        assertEquals(11, latest.picks().stream().map(p -> p.player().playerId()).distinct().count());
        assertEquals(1, latest.recordedFixtures());
        assertEquals(earlier, service.team(1));
        assertEquals("INSUFFICIENT_DATA", service.team(38).status());
    }

    @Test
    void multipleAppearancesBlockSelectionEvenIfOneRatingIsNull() {
        fixture(104, 1, 2026, "FINISHED");
        stats(1, 104, 2026, "PLAYED", null);
        var team = service.team(1);
        assertEquals("MULTIPLE_MATCHES", team.status());
        assertNull(team.totalRating());
        assertTrue(team.picks().stream().allMatch(pick -> pick.player() == null));
        assertEquals(1, team.conflicts().size());
        assertEquals(1, team.conflicts().getFirst().playerId());
        assertEquals(java.util.List.of(100, 104), team.conflicts().getFirst().fixtureIds());
    }

    @Test
    void worstOfWeekExcludesSubsUnder45MinutesAndNullRatingAndComputesGw12SampleWithMatchInfo() {
        // Seed a clean GW12 with 2 clubs (1=Home, 2=Away, score 0-4) and realistic GW12 worst-XI ratings (total 64.50)
        jdbc.update("INSERT INTO season_clubs (league_id, season_year, club_id) VALUES (39, 2026, 1), (39, 2026, 2)");
        fixtureWithScore(200, 12, 2026, "FINISHED", 1, 2, 0, 4);
        jdbc.update("""
                INSERT INTO fixture_lineups (fixture_id, club_id, league_id, season_year, formation)
                VALUES (200, 1, 39, 2026, '4-2-3-1'),
                       (200, 2, 39, 2026, '4-2-3-1')
                """);

        Object[][] gw12Worst = {
                {201, "Senne Lammens", 1, "GK", "4.80", 90},
                {202, "Pep Chavarria", 2, "LB", "5.90", 90},
                {203, "David Affengruber", 1, "CB", "5.90", 90},
                {204, "Wesley Fofana", 2, "CB", "5.50", 55},
                {205, "Abdoul Ouattara", 1, "RB", "5.90", 90},
                {206, "Mamadou Sangare", 2, "CM", "6.10", 90},
                {207, "Romeo Lavia", 2, "CM", "6.30", 90},
                {208, "Jordan Henderson", 2, "CM", "6.10", 84},
                {209, "Morgan Rogers", 2, "LW", "6.10", 90},
                {210, "William Osula", 2, "ST", "5.70", 66},
                {211, "Abdul Fatawu Issahaku", 1, "RW", "6.20", 90},
        };
        for (Object[] row : gw12Worst) {
            int id = (int) row[0];
            String name = (String) row[1];
            int clubId = (int) row[2];
            String pos = (String) row[3];
            String rating = (String) row[4];
            int mins = (int) row[5];
            namedPlayer(id, name, pos);
            detailedStats(id, 200, clubId, "PLAYED", rating, mins, 0, 0, id == 204 ? 1 : 0, 0);
            lineupRole(200, clubId, id, "STARTER");
        }
        // Add extra stats ONLY for Lammens (201) -> Fofana (204) keeps null extra fields
        jdbc.update("""
                INSERT INTO manual_fixture_player_extra_stats
                (fixture_id, player_id, league_id, season_year, club_id, saves, expected_goals, expected_assists, tackles, recoveries, source, fetched_at)
                VALUES (200, 201, 39, 2026, 1, 3, 0.00, 0.00, 0, 4, 'FPL', CURRENT_TIMESTAMP)
                """);

        // Disqualified lower-rated players that MUST be ignored by worst-of-week:
        // 1) SUB_USED with rating 3.00 and 60 minutes
        namedPlayer(220, "Sub Used GK", "GK");
        detailedStats(220, 200, 1, "PLAYED", "3.00", 60, 0, 0, 0, 0);
        lineupRole(200, 1, 220, "SUB_USED");
        // 2) STARTER with 44 minutes (< 45) and rating 3.00
        namedPlayer(221, "Red Card Early RB", "RB");
        detailedStats(221, 200, 1, "PLAYED", "3.00", 44, 0, 0, 0, 1);
        lineupRole(200, 1, 221, "STARTER");
        // 3) STARTER with 90 minutes but NULL rating
        namedPlayer(222, "Unrated Starter ST", "ST");
        detailedStats(222, 200, 1, "PLAYED", null, 90, 0, 0, 0, 0);
        lineupRole(200, 1, 222, "STARTER");

        var worst = service.worst(12);
        assertEquals("COMPLETE", worst.status());
        assertEquals(new BigDecimal("64.50"), worst.totalRating());
        assertEquals(11, worst.candidateCount());

        var gk = worst.picks().getFirst().player();
        assertEquals("Senne Lammens", gk.name());
        assertEquals(new BigDecimal("4.80"), gk.rating());
        assertNotNull(gk.match());
        assertTrue(gk.match().home());
        assertEquals("Current club", gk.match().opponent());
        assertEquals(0, gk.match().goalsFor());
        assertEquals(4, gk.match().goalsAgainst());
        assertEquals(90, gk.match().minutes());
        assertEquals(3, gk.match().saves());
        assertEquals(4, gk.match().recoveries());

        // Away player (Wesley Fofana, club 2): away perspective 4-0, yellowCards=1, missing extra stats stay null
        var rcb = worst.picks().stream().filter(p -> p.player().playerId() == 204).findFirst().orElseThrow().player();
        assertFalse(rcb.match().home());
        assertEquals("Historical club", rcb.match().opponent());
        assertEquals(4, rcb.match().goalsFor());
        assertEquals(0, rcb.match().goalsAgainst());
        assertEquals(1, rcb.match().yellowCards());
        assertNull(rcb.match().xg());
        assertNull(rcb.match().tackles());
    }

    private void namedPlayer(int id, String name, String position) {
        jdbc.update("INSERT INTO players VALUES (?,?)", id, name);
        if (position != null) {
            jdbc.update("INSERT INTO player_specific_positions VALUES (39,2026,?,?)", id, position);
            jdbc.update("INSERT INTO player_eligible_positions VALUES (39,2026,?,?)", id, position);
        }
    }

    private void fixtureWithScore(int id, int week, int season, String status, int homeClub, int awayClub, int homeGoals, int awayGoals) {
        jdbc.update("""
                INSERT INTO fixtures (id,league_id,season_year,home_club_id,away_club_id,gameweek,
                    match_date,status,provider_status,home_goals,away_goals,payload_hash,synced_at)
                VALUES (?,39,?,?,?,?,DATE '2026-11-29',?,'FT',?,?,?,CURRENT_TIMESTAMP)
                """, id, season, homeClub, awayClub, week, status, homeGoals, awayGoals, "0".repeat(64));
    }

    private void detailedStats(int id, int fixture, int clubId, String participation, String rating,
                               int minutes, int goals, int assists, int yc, int rc) {
        jdbc.update("""
                INSERT INTO manual_fixture_player_stats (fixture_id,player_id,club_id,league_id,
                    season_year,participation_status,rating,minutes,goals,assists,yellow_cards,red_cards)
                VALUES (?,?,?,39,2026,?,?,?,?,?,?,?)
                """, fixture, id, clubId, participation, rating == null ? null : new BigDecimal(rating),
                minutes, goals, assists, yc, rc);
    }

    private void lineupRole(int fixtureId, int clubId, int playerId, String role) {
        jdbc.update("INSERT INTO fixture_lineup_players (fixture_id,club_id,player_id,role) VALUES (?,?,?,?)",
                fixtureId, clubId, playerId, role);
    }

    private void player(int id, String position) {
        jdbc.update("INSERT INTO players VALUES (?,?)", id, "Player " + id);
        if (position != null) {
            jdbc.update("INSERT INTO player_specific_positions VALUES (39,2026,?,?)", id, position);
            jdbc.update("INSERT INTO player_eligible_positions VALUES (39,2026,?,?)", id, position);
        }
    }

    private void fixture(int id, int week, int season, String status) {
        jdbc.update("""
                INSERT INTO fixtures (id,league_id,season_year,home_club_id,away_club_id,gameweek,
                    match_date,status,provider_status,payload_hash,synced_at)
                VALUES (?,39,?,1,2,?,DATE '2026-08-21',?,'FT',?,CURRENT_TIMESTAMP)
                """, id, season, week, status, "0".repeat(64));
    }

    private void stats(int id, int fixture, int season, String participation, String rating) {
        jdbc.update("""
                INSERT INTO manual_fixture_player_stats (fixture_id,player_id,club_id,league_id,
                    season_year,participation_status,rating) VALUES (?,?,1,39,?,?,?)
                """, fixture, id, season, participation, rating == null ? null : new BigDecimal(rating));
    }
}
