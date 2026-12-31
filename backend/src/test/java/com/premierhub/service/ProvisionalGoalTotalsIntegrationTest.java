package com.premierhub.service;

import com.premierhub.web.dto.ClubStatisticsResponse;
import com.premierhub.web.dto.PlayerResponse;
import com.premierhub.web.dto.PlayerSeasonProfileResponse.Totals;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Goals and assists must be the same on the player list, the club statistics and
 * the player profile: all three add provisional FPL rows with the same rule.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:provisional-goal-totals-test;MODE=MySQL;DB_CLOSE_DELAY=-1")
@Transactional
class ProvisionalGoalTotalsIntegrationTest {
    private static final int UNITED = 9001;
    private static final int ALBION = 9002;
    private static final int CITY = 9003;

    private static final int BRUNO = 9101;
    private static final int TRANSFERRED = 9102;
    private static final int PROVISIONAL_ONLY = 9103;
    private static final int UNUSED_SUB = 9104;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private FootballQueries footballQueries;

    @Autowired
    private ClubStatisticsService clubStatistics;

    @Autowired
    private PlayerSeasonProfileService profiles;

    @BeforeEach
    void seed() {
        jdbc.update("INSERT INTO seasons VALUES (39, 2026)");
        jdbc.update("INSERT INTO clubs VALUES (9001, 'Test United', 'A'), (9002, 'Test Albion', 'B'), (9003, 'Test City', 'C')");
        jdbc.update("INSERT INTO season_clubs VALUES (39, 2026, 9001), (39, 2026, 9002), (39, 2026, 9003)");
        fixture(95101, "2026-08-15", "FINISHED", UNITED, ALBION);
        fixture(95102, "2026-08-22", "FINISHED", CITY, UNITED);
        fixture(95103, "2026-09-05", "FINISHED", UNITED, CITY);   // only provisional rows so far
        fixture(95104, "2026-10-10", "FINISHED", ALBION, CITY);   // after the transfer
        fixture(95105, "2026-12-30", "LIVE", ALBION, UNITED);      // still being played

        player(BRUNO, "Bruno Test", UNITED, "2026-08-01", null);
        player(PROVISIONAL_ONLY, "Provisional Only", UNITED, "2026-08-01", null);
        player(UNUSED_SUB, "Unused Sub", UNITED, "2026-08-01", null);
        player(TRANSFERRED, "Mid Season Move", UNITED, "2026-08-01", "2026-09-30");
        membership(TRANSFERRED, ALBION, "2026-09-30", null);

        // Bruno: 7 imported goals and 3 assists in two rated matches, then 1 provisional goal.
        official(95101, BRUNO, UNITED, "7.00", 90, 4, 2);
        official(95102, BRUNO, UNITED, "8.00", 90, 3, 1);
        provisional(95103, BRUNO, UNITED, 90, 1, 1);
        // A live match never counts, even with a provisional row.
        provisional(95105, BRUNO, UNITED, 60, 2, 0);
        // 0 minutes: the row exists in FPL but the player did not play.
        provisional(95103, UNUSED_SUB, UNITED, 0, 1, 0);
        // Only FPL numbers so far.
        provisional(95103, PROVISIONAL_ONLY, UNITED, 75, 1, 0);
        // Imported goal for the old club, provisional goals for the new club.
        official(95101, TRANSFERRED, UNITED, "6.50", 90, 1, 0);
        provisional(95104, TRANSFERRED, ALBION, 90, 2, 1);
    }

    @Test
    void provisionalGoalInFinishedMatchIsCountedOnEveryScreen() {
        PlayerResponse listed = listed(BRUNO);
        assertEquals(8, listed.goals());
        assertEquals(4, listed.assists());
        assertEquals(8, clubRow(UNITED, BRUNO).goals());
        assertEquals(4, clubRow(UNITED, BRUNO).assists());
        assertEquals(8, profile(BRUNO).goals());
        assertEquals(4, profile(BRUNO).assists());
    }

    @Test
    void officialImportOfTheSameMatchKeepsTheTotalAndDoesNotDoubleCount() {
        official(95103, BRUNO, UNITED, "7.50", 90, 1, 1);

        assertEquals(8, listed(BRUNO).goals());
        assertEquals(8, clubRow(UNITED, BRUNO).goals());
        assertEquals(3, clubRow(UNITED, BRUNO).appearances());
        assertEquals(270, clubRow(UNITED, BRUNO).minutes());
        assertEquals(8, profile(BRUNO).goals());
        assertEquals(3, profile(BRUNO).appearances());
    }

    @Test
    void liveMatchAndZeroMinuteRowsAreNotCounted() {
        ClubStatisticsResponse.PlayerStatistics bruno = clubRow(UNITED, BRUNO);
        assertEquals(3, bruno.appearances());
        assertEquals(270, bruno.minutes());

        assertEquals(0, listed(UNUSED_SUB).goals());
        assertTrue(clubStatistics.statistics(UNITED, 2026).players().stream()
                .noneMatch(row -> row.playerId() == UNUSED_SUB));
        assertEquals(0, profile(UNUSED_SUB).goals());
    }

    @Test
    void provisionalOnlyPlayerGetsTheProvisionalTotal() {
        assertEquals(1, listed(PROVISIONAL_ONLY).goals());
        assertEquals(0, listed(PROVISIONAL_ONLY).assists());
        ClubStatisticsResponse.PlayerStatistics row = clubRow(UNITED, PROVISIONAL_ONLY);
        assertEquals(1, row.appearances());
        assertEquals(75, row.minutes());
        assertEquals(1, row.goals());
        assertNull(row.averageRating());
        assertEquals(0, row.ratedAppearances());
        assertEquals(1, profile(PROVISIONAL_ONLY).goals());
    }

    @Test
    void transferredPlayerKeepsEachGoalWithTheClubOfThatMatch() {
        assertEquals(ALBION, listed(TRANSFERRED).clubId());
        assertEquals(3, listed(TRANSFERRED).goals());
        assertEquals(1, listed(TRANSFERRED).assists());
        assertEquals(1, clubRow(UNITED, TRANSFERRED).goals());
        assertEquals(2, clubRow(ALBION, TRANSFERRED).goals());
        assertEquals(1, clubRow(ALBION, TRANSFERRED).assists());
        assertEquals(3, profile(TRANSFERRED).goals());
    }

    @Test
    void ratingsAndRatedAppearancesIgnoreProvisionalRows() {
        PlayerResponse listed = listed(BRUNO);
        assertEquals(7.5, listed.averageRating(), 0.00001);
        assertEquals(2, listed.ratedAppearances());
        ClubStatisticsResponse united = clubStatistics.statistics(UNITED, 2026);
        assertEquals(7.5, clubRow(UNITED, BRUNO).averageRating(), 0.00001);
        assertEquals(2, clubRow(UNITED, BRUNO).ratedAppearances());
        assertEquals(3, united.ratedAppearances());
        assertEquals((7.0 + 8.0 + 6.5) / 3, united.averageRating(), 0.00001);
        assertEquals(2, united.recordedMatches());
        assertEquals(2, profile(BRUNO).ratedMatches());
    }

    @Test
    void asOfOnlyCountsMatchesPlayedByThatDate() {
        PlayerResponse beforeProvisionalMatch = footballQueries
                .player(BRUNO, 2026, LocalDate.parse("2026-09-01")).orElseThrow();
        assertEquals(7, beforeProvisionalMatch.goals());
        PlayerResponse afterProvisionalMatch = footballQueries
                .player(BRUNO, 2026, LocalDate.parse("2026-09-05")).orElseThrow();
        assertEquals(8, afterProvisionalMatch.goals());
    }

    @Test
    void playerListMatchesProfileTotalsForEverySamplePlayer() {
        List<PlayerResponse> players = footballQueries.players(2026, null, null);
        assertEquals(4, players.size());
        for (PlayerResponse player : players) {
            Totals totals = profile(player.id());
            assertEquals(totals.goals(), player.goals(), "goals of " + player.name());
            assertEquals(totals.assists(), player.assists(), "assists of " + player.name());
        }
    }

    private PlayerResponse listed(int playerId) {
        return footballQueries.players(2026, null, null).stream()
                .filter(player -> player.id() == playerId).findFirst().orElseThrow();
    }

    private ClubStatisticsResponse.PlayerStatistics clubRow(int clubId, int playerId) {
        return clubStatistics.statistics(clubId, 2026).players().stream()
                .filter(row -> row.playerId() == playerId).findFirst().orElseThrow();
    }

    private Totals profile(int playerId) {
        return profiles.seasonProfile(playerId, 2026).totals();
    }

    private void fixture(int id, String date, String status, int home, int away) {
        jdbc.update("""
                INSERT INTO fixtures (id, league_id, season_year, home_club_id, away_club_id,
                  gameweek, match_date, status, provider_status, home_goals, away_goals, payload_hash, synced_at)
                VALUES (?, 39, 2026, ?, ?, 1, ?, ?, ?, 0, 0, 'h', CURRENT_TIMESTAMP)
                """, id, home, away, LocalDate.parse(date), status, status);
    }

    private void player(int id, String name, int clubId, String start, String end) {
        jdbc.update("INSERT INTO players VALUES (?, ?)", id, name);
        membership(id, clubId, start, end);
    }

    private void membership(int playerId, int clubId, String start, String end) {
        jdbc.update("""
                INSERT INTO player_season_stats (league_id, season_year, player_id, club_id, position, goals, assists)
                VALUES (39, 2026, ?, ?, 'MIDFIELDER', 0, 0)
                """, playerId, clubId);
        jdbc.update("""
                INSERT INTO manual_player_memberships (league_id, season_year, player_id, club_id, start_date, end_date)
                VALUES (39, 2026, ?, ?, ?, ?)
                """, playerId, clubId, LocalDate.parse(start), end == null ? null : LocalDate.parse(end));
    }

    private void official(int fixtureId, int playerId, int clubId, String rating, int minutes, int goals, int assists) {
        jdbc.update("""
                INSERT INTO manual_fixture_player_stats
                (fixture_id, player_id, league_id, season_year, club_id, participation_status,
                 rating, fantasy_points, minutes, goals, assists, yellow_cards, red_cards)
                VALUES (?, ?, 39, 2026, ?, 'PLAYED', ?, ?, ?, ?, ?, 0, 0)
                """, fixtureId, playerId, clubId, new BigDecimal(rating), new BigDecimal(rating),
                minutes, goals, assists);
    }

    private void provisional(int fixtureId, int playerId, int clubId, int minutes, int goals, int assists) {
        jdbc.update("""
                INSERT INTO fpl_provisional_player_stats
                (fixture_id, player_id, league_id, season_year, club_id, minutes, goals, assists,
                 yellow_cards, red_cards, fpl_status, fetched_at)
                VALUES (?, ?, 39, 2026, ?, ?, ?, ?, 0, 0, 'PROVISIONAL', CURRENT_TIMESTAMP)
                """, fixtureId, playerId, clubId, minutes, goals, assists);
    }
}
