package com.premierhub.fanrating;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** SQL for fan ratings. Every query covers a whole fixture or gameweek; never one query per player. */
@Repository
class FanRatingRepository {
    static final int LEAGUE = 39;
    static final int SEASON = 2026;

    record Fixture(int id, int gameweek, int homeClubId, int awayClubId, String status,
                   LocalDate matchDate, String kickoffUtc) {
        boolean plays(int clubId) { return clubId == homeClubId || clubId == awayClubId; }
    }

    /** official=true: manual_fixture_player_stats; minutes is null unless the player PLAYED with known minutes. */
    record Minutes(boolean official, int clubId, int playerId, Integer minutes) { }

    record OwnScore(long ballotId, int clubId, Instant lockedAt, Integer playerId, BigDecimal score) { }

    record Aggregate(int clubId, int playerId, BigDecimal average, int count) { }

    record GapCandidate(int fixtureId, int clubId, int playerId, String name, String club,
                        BigDecimal average, int count, BigDecimal rating) { }

    record FixtureClub(int fixtureId, int clubId) { }

    private final JdbcTemplate jdbc;

    FanRatingRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    Optional<Fixture> fixture(int fixtureId) {
        return jdbc.query("""
                SELECT f.id, f.gameweek, f.home_club_id, f.away_club_id, f.status, f.match_date, fd.kickoff_utc
                FROM fixtures f LEFT JOIN football_data_fixtures fd ON fd.fixture_id = f.id
                WHERE f.id = ? AND f.league_id = ? AND f.season_year = ?
                """, (rs, row) -> fixture(rs), fixtureId, LEAGUE, SEASON).stream().findFirst();
    }

    private static Fixture fixture(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Fixture(rs.getInt("id"), rs.getInt("gameweek"), rs.getInt("home_club_id"),
                rs.getInt("away_club_id"), rs.getString("status"), rs.getObject("match_date", LocalDate.class),
                rs.getString("kickoff_utc"));
    }

    /** Official and provisional FPL minutes of one fixture in a single round trip. */
    List<Minutes> minutes(int fixtureId) {
        return jdbc.query("""
                SELECT 1 AS official, club_id, player_id,
                       CASE WHEN participation_status = 'PLAYED' THEN minutes END AS minutes
                FROM manual_fixture_player_stats WHERE fixture_id = ?
                UNION ALL
                SELECT 0 AS official, club_id, player_id, minutes
                FROM fpl_provisional_player_stats WHERE fixture_id = ?
                """, (rs, row) -> new Minutes(rs.getInt("official") == 1, rs.getInt("club_id"),
                rs.getInt("player_id"), rs.getObject("minutes", Integer.class)), fixtureId, fixtureId);
    }

    /** Own ballots for one fixture: by account when signed in, otherwise by guest key. */
    List<OwnScore> ownScores(int fixtureId, Long accountId, String guestKey) {
        String owner = accountId != null ? "b.account_id = ?" : "b.guest_key = ?";
        Object value = accountId != null ? accountId : guestKey;
        return jdbc.query("""
                SELECT b.id, b.club_id, b.locked_at, s.player_id, s.score
                FROM fan_rating_ballots b LEFT JOIN fan_rating_scores s ON s.ballot_id = b.id
                WHERE b.fixture_id = ? AND %s
                ORDER BY b.club_id, s.player_id
                """.formatted(owner), (rs, row) -> new OwnScore(rs.getLong("id"), rs.getInt("club_id"),
                rs.getTimestamp("locked_at").toInstant(), rs.getObject("player_id", Integer.class),
                rs.getBigDecimal("score")), fixtureId, value);
    }

    List<Aggregate> aggregates(int fixtureId) {
        return jdbc.query("""
                SELECT b.club_id, s.player_id, AVG(s.score) AS average, COUNT(*) AS votes
                FROM fan_rating_ballots b JOIN fan_rating_scores s ON s.ballot_id = b.id
                WHERE b.fixture_id = ?
                GROUP BY b.club_id, s.player_id
                """, (rs, row) -> new Aggregate(rs.getInt("club_id"), rs.getInt("player_id"),
                rs.getBigDecimal("average"), rs.getInt("votes")), fixtureId);
    }

    /** Inserts ballot + scores; caller runs this inside one transaction. Duplicate owner -> DuplicateKeyException. */
    long insertBallot(int fixtureId, int clubId, Long accountId, String guestKey, Instant lockedAt,
                      List<FanRatingData.ScoreInput> scores) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO fan_rating_ballots (fixture_id, club_id, account_id, guest_key, locked_at)
                    VALUES (?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setInt(1, fixtureId);
            statement.setInt(2, clubId);
            statement.setObject(3, accountId);
            statement.setString(4, guestKey);
            statement.setTimestamp(5, Timestamp.from(lockedAt));
            return statement;
        }, keys);
        long ballotId = keys.getKeyAs(Number.class).longValue();
        jdbc.batchUpdate("INSERT INTO fan_rating_scores (ballot_id, player_id, score) VALUES (?, ?, ?)",
                scores, scores.size(), (statement, score) -> {
                    statement.setLong(1, ballotId);
                    statement.setInt(2, score.playerId());
                    statement.setBigDecimal(3, score.score());
                });
        return ballotId;
    }

    /**
     * Attaches this browser's guest ballots to the account. A ballot for a (fixture, club) the account
     * already rated stays a separate guest ballot; the unique key decides races, not a prior read.
     * Two queries when there is nothing to link, which is the common case after the first call.
     */
    int linkGuestBallots(long accountId, String guestKey) {
        List<FixtureClub> unlinked = jdbc.query(
                "SELECT fixture_id, club_id FROM fan_rating_ballots WHERE guest_key = ? AND account_id IS NULL",
                (rs, row) -> new FixtureClub(rs.getInt("fixture_id"), rs.getInt("club_id")), guestKey);
        if (unlinked.isEmpty()) return 0;
        Set<FixtureClub> owned = new HashSet<>(jdbc.query(
                "SELECT fixture_id, club_id FROM fan_rating_ballots WHERE account_id = ?",
                (rs, row) -> new FixtureClub(rs.getInt("fixture_id"), rs.getInt("club_id")), accountId));
        int linked = 0;
        for (FixtureClub ballot : unlinked) {
            if (owned.contains(ballot)) continue;
            try {
                linked += jdbc.update("""
                        UPDATE fan_rating_ballots SET account_id = ?
                        WHERE guest_key = ? AND fixture_id = ? AND club_id = ? AND account_id IS NULL
                        """, accountId, guestKey, ballot.fixtureId(), ballot.clubId());
            } catch (DuplicateKeyException concurrentAccountBallot) {
                // The account locked the same club meanwhile: keep both ballots, show the account's.
            }
        }
        return linked;
    }

    /** Players of a gameweek with an official SofaScore rating and at least minVotes fan votes. */
    List<GapCandidate> gapCandidates(int gameweek, int minVotes) {
        return jdbc.query("""
                SELECT b.fixture_id, b.club_id, s.player_id, p.name, c.name AS club_name,
                       AVG(s.score) AS average, COUNT(*) AS votes, m.rating
                FROM fixtures f
                JOIN fan_rating_ballots b ON b.fixture_id = f.id
                JOIN fan_rating_scores s ON s.ballot_id = b.id
                JOIN manual_fixture_player_stats m ON m.fixture_id = b.fixture_id AND m.player_id = s.player_id
                    AND m.club_id = b.club_id AND m.participation_status = 'PLAYED' AND m.rating IS NOT NULL
                JOIN players p ON p.id = s.player_id
                JOIN clubs c ON c.id = b.club_id
                WHERE f.gameweek = ? AND f.league_id = ? AND f.season_year = ?
                GROUP BY b.fixture_id, b.club_id, s.player_id, p.name, c.name, m.rating
                HAVING COUNT(*) >= ?
                """, (rs, row) -> new GapCandidate(rs.getInt("fixture_id"), rs.getInt("club_id"),
                rs.getInt("player_id"), rs.getString("name"), rs.getString("club_name"),
                rs.getBigDecimal("average"), rs.getInt("votes"), rs.getBigDecimal("rating")),
                gameweek, LEAGUE, SEASON, minVotes);
    }
}
