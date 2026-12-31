package com.premierhub.sync;

import com.premierhub.dbidle.FixturesSyncedEvent;
import com.premierhub.service.FootballQueries;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
public class FootballDataSync {
    private static final Logger log = LoggerFactory.getLogger(FootballDataSync.class);
    private static final int LEAGUE = FootballQueries.LEAGUE_ID; // Internal PL: provider competition 2021 -> 39.
    private static final int SEASON = FootballDataBatch.SEASON;
    private static final int ID_BASE = 1_000_000_000;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final FootballDataClient client;
    private final ApplicationEventPublisher events;

    public FootballDataSync(JdbcTemplate jdbc, TransactionTemplate transactions, FootballDataClient client,
                            ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.client = client;
        this.events = events;
    }

    public Result sync() throws IOException, InterruptedException {
        // All HTTP calls and validation finish before opening the write transaction.
        return importBatch(client.download());
    }

    public Result importBatch(FootballDataBatch batch) {
        Result result = write(batch);
        // Committed: the in-memory match schedule (MatchWindowSchedule) reads the new kickoff times and statuses.
        events.publishEvent(new FixturesSyncedEvent(result.fixtures()));
        return result;
    }

    /**
     * Reads the season once (mappings, clubs, fixtures, standings), compares in memory and writes only the rows
     * that changed, in batches. A second run with the same data writes nothing. Only the payload hash changing
     * (for example the provider's lastUpdated) is not a change; when a fixture is written, its payload_hash and
     * synced_at are refreshed too.
     */
    private Result write(FootballDataBatch batch) {
        return transactions.execute(tx -> {
            guardSeason();
            Integer seasonRows = jdbc.queryForObject("SELECT COUNT(*) FROM seasons WHERE league_id=? AND season_year=?",
                    Integer.class, LEAGUE, SEASON);
            if (seasonRows == null || seasonRows == 0) {
                jdbc.update("INSERT INTO seasons (league_id, season_year) VALUES (?, ?)", LEAGUE, SEASON);
            }
            int teamsInserted = writeTeams(batch.teams());
            int[] fixtureCounts = writeFixtures(batch.fixtures());
            writeStandings(batch.standings());
            return new Result(teamsInserted, fixtureCounts[0], fixtureCounts[1],
                    batch.teams().size(), batch.fixtures().size(), batch.standings().size());
        });
    }

    private int writeTeams(List<FootballDataBatch.Team> teams) {
        Map<Integer, Integer> mapped = new HashMap<>();
        jdbc.query("SELECT provider_id, club_id FROM football_data_teams",
                (RowCallbackHandler) rs -> mapped.put(rs.getInt("provider_id"), rs.getInt("club_id")));
        Map<Integer, String> clubNames = new HashMap<>();
        jdbc.query("SELECT id, name FROM clubs", (RowCallbackHandler) rs -> clubNames.put(rs.getInt("id"), rs.getString("name")));
        Set<Integer> seasonClubs = new HashSet<>(jdbc.queryForList(
                "SELECT club_id FROM season_clubs WHERE league_id=? AND season_year=?", Integer.class, LEAGUE, SEASON));

        List<Object[]> newClubs = new ArrayList<>();
        List<Object[]> newMappings = new ArrayList<>();
        List<Object[]> renamed = new ArrayList<>();
        List<Object[]> newSeasonClubs = new ArrayList<>();
        for (var team : teams) {
            int internal = internalId(team.id());
            Integer clubId = mapped.get(team.id());
            if (clubId == null) {
                if (clubNames.containsKey(internal)) {
                    throw new IllegalStateException("Internal ID collision in clubs: " + internal);
                }
                newClubs.add(new Object[]{internal, team.name()});
                newMappings.add(new Object[]{team.id(), internal});
            } else {
                requireMapping(clubId, internal);
                if (!Objects.equals(clubNames.get(internal), team.name())) {
                    renamed.add(new Object[]{team.name(), internal});
                }
            }
            if (!seasonClubs.contains(internal)) {
                newSeasonClubs.add(new Object[]{LEAGUE, SEASON, internal});
            }
        }
        batch("INSERT INTO clubs (id, name, city) VALUES (?, ?, NULL)", newClubs);
        batch("INSERT INTO football_data_teams (provider_id, club_id) VALUES (?, ?)", newMappings);
        batch("UPDATE clubs SET name=? WHERE id=?", renamed);
        batch("INSERT INTO season_clubs (league_id, season_year, club_id) VALUES (?, ?, ?)", newSeasonClubs);
        return newClubs.size();
    }

    /** Returns {fixtures inserted, fixtures inserted or with a status/score change}. */
    private int[] writeFixtures(List<FootballDataBatch.Fixture> fixtures) {
        Map<Integer, StoredFixture> stored = new HashMap<>();
        jdbc.query("""
                SELECT m.provider_id, m.fixture_id, m.kickoff_utc, m.provider_status AS mapping_status,
                       f.id, f.league_id, f.season_year, f.home_club_id, f.away_club_id, f.gameweek, f.match_date,
                       f.status, f.provider_status, f.home_goals, f.away_goals
                FROM football_data_fixtures m
                LEFT JOIN fixtures f ON f.id=m.fixture_id
                """, (RowCallbackHandler) rs -> {
            boolean inSeason = rs.getObject("id") != null && rs.getInt("league_id") == LEAGUE
                    && rs.getInt("season_year") == SEASON;
            Date matchDate = rs.getDate("match_date");
            stored.put(rs.getInt("provider_id"), new StoredFixture(rs.getInt("fixture_id"), inSeason,
                    rs.getString("kickoff_utc"), rs.getString("mapping_status"),
                    nullableInt(rs, "home_club_id"), nullableInt(rs, "away_club_id"), nullableInt(rs, "gameweek"),
                    matchDate == null ? null : matchDate.toLocalDate(), rs.getString("status"),
                    rs.getString("provider_status"), nullableInt(rs, "home_goals"), nullableInt(rs, "away_goals")));
        });
        requireUnusedFixtureIds(fixtures.stream().filter(f -> !stored.containsKey(f.id()))
                .map(f -> internalId(f.id())).toList());

        Timestamp now = Timestamp.from(Instant.now());
        List<Object[]> fixtureInserts = new ArrayList<>();
        List<Object[]> mappingInserts = new ArrayList<>();
        List<Object[]> fixtureUpdates = new ArrayList<>();
        List<Object[]> mappingUpdates = new ArrayList<>();
        List<Object[]> kickoffOnlyUpdates = new ArrayList<>();
        int changed = 0;
        for (var fixture : fixtures) {
            int internal = internalId(fixture.id());
            int home = internalId(fixture.home());
            int away = internalId(fixture.away());
            LocalDate date = fixture.kickoff().atOffset(ZoneOffset.UTC).toLocalDate();
            String kickoff = fixture.kickoff().toString();
            StoredFixture existing = stored.get(fixture.id());
            if (existing == null) {
                fixtureInserts.add(new Object[]{internal, LEAGUE, SEASON, home, away, fixture.round(), Date.valueOf(date),
                        fixture.status(), fixture.status(), fixture.homeGoals(), fixture.awayGoals(),
                        hash(fixture.payload()), now});
                mappingInserts.add(new Object[]{fixture.id(), internal, kickoff, fixture.providerStatus()});
                changed++;
                continue;
            }
            requireMapping(existing.fixtureId(), internal);
            if (!existing.inSeason()) {
                throw new IllegalStateException("Mapped fixture belongs to a different season");
            }
            boolean regressedFromFinished = "FINISHED".equals(existing.status()) && !"FINISHED".equals(fixture.status());
            String effectiveStatus = regressedFromFinished ? existing.status() : fixture.status();
            String effectiveProviderStatus = regressedFromFinished ? existing.providerStatus() : fixture.status();
            Integer effectiveHomeGoals = regressedFromFinished ? existing.homeGoals() : fixture.homeGoals();
            Integer effectiveAwayGoals = regressedFromFinished ? existing.awayGoals() : fixture.awayGoals();
            if (regressedFromFinished) {
                log.warn("Prevented status regression for FINISHED fixture id={} (providerId={}): "
                                + "keeping status={} score={}-{}, ignoring incoming status={} (providerStatus={})",
                        internal, fixture.id(), existing.status(), existing.homeGoals(), existing.awayGoals(),
                        fixture.status(), fixture.providerStatus());
            }
            boolean fixtureDiffers = !Objects.equals(existing.homeClubId(), home)
                    || !Objects.equals(existing.awayClubId(), away)
                    || !Objects.equals(existing.gameweek(), fixture.round())
                    || !Objects.equals(existing.matchDate(), date)
                    || !Objects.equals(existing.status(), effectiveStatus)
                    || !Objects.equals(existing.providerStatus(), effectiveProviderStatus)
                    || !Objects.equals(existing.homeGoals(), effectiveHomeGoals)
                    || !Objects.equals(existing.awayGoals(), effectiveAwayGoals);
            // After a prevented regression the mapping keeps its provider status; only the kickoff follows.
            boolean mappingDiffers = !Objects.equals(existing.kickoffUtc(), kickoff)
                    || (!regressedFromFinished && !Objects.equals(existing.mappingStatus(), fixture.providerStatus()));
            if (fixtureDiffers || mappingDiffers) {
                fixtureUpdates.add(new Object[]{home, away, fixture.round(), Date.valueOf(date), effectiveStatus,
                        effectiveProviderStatus, effectiveHomeGoals, effectiveAwayGoals, hash(fixture.payload()), now,
                        internal, LEAGUE, SEASON});
            }
            if (mappingDiffers) {
                if (regressedFromFinished) {
                    kickoffOnlyUpdates.add(new Object[]{kickoff, fixture.id()});
                } else {
                    mappingUpdates.add(new Object[]{kickoff, fixture.providerStatus(), fixture.id()});
                }
            }
            if (!Objects.equals(existing.status(), effectiveStatus)
                    || !Objects.equals(existing.homeGoals(), effectiveHomeGoals)
                    || !Objects.equals(existing.awayGoals(), effectiveAwayGoals)) {
                changed++;
            }
        }
        batch("""
                INSERT INTO fixtures (id, league_id, season_year, home_club_id, away_club_id,
                  gameweek, match_date, status, provider_status, home_goals, away_goals, payload_hash, synced_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, fixtureInserts);
        batch("INSERT INTO football_data_fixtures (provider_id, fixture_id, kickoff_utc, provider_status) "
                + "VALUES (?, ?, ?, ?)", mappingInserts);
        int[] updated = batch("""
                UPDATE fixtures SET home_club_id=?, away_club_id=?, gameweek=?, match_date=?, status=?,
                  provider_status=?, home_goals=?, away_goals=?, payload_hash=?, synced_at=?
                WHERE id=? AND league_id=? AND season_year=?
                """, fixtureUpdates);
        for (int rows : updated) {
            if (rows != 1 && rows != Statement.SUCCESS_NO_INFO) {
                throw new IllegalStateException("Mapped fixture belongs to a different season");
            }
        }
        batch("UPDATE football_data_fixtures SET kickoff_utc=?, provider_status=? WHERE provider_id=?", mappingUpdates);
        batch("UPDATE football_data_fixtures SET kickoff_utc=? WHERE provider_id=?", kickoffOnlyUpdates);
        return new int[]{fixtureInserts.size(), changed};
    }

    private void requireUnusedFixtureIds(List<Integer> ids) {
        if (ids.isEmpty()) {
            return;
        }
        String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        List<Integer> taken = jdbc.queryForList("SELECT id FROM fixtures WHERE id IN (" + placeholders + ")",
                Integer.class, ids.toArray());
        if (!taken.isEmpty()) {
            throw new IllegalStateException("Internal ID collision in fixtures: " + taken.getFirst());
        }
    }

    private void writeStandings(List<FootballDataBatch.Standing> standings) {
        Map<Integer, List<Integer>> stored = new HashMap<>();
        jdbc.query("""
                SELECT club_id, position, played, won, drawn, lost, goals_for, goals_against, goal_difference, points
                FROM standings WHERE league_id=? AND season_year=?
                """, (RowCallbackHandler) rs -> stored.put(rs.getInt("club_id"), List.of(rs.getInt("position"),
                rs.getInt("played"), rs.getInt("won"), rs.getInt("drawn"), rs.getInt("lost"), rs.getInt("goals_for"),
                rs.getInt("goals_against"), rs.getInt("goal_difference"), rs.getInt("points"))), LEAGUE, SEASON);
        List<Object[]> inserts = new ArrayList<>();
        List<Object[]> updates = new ArrayList<>();
        for (var row : standings) {
            int internal = internalId(row.team());
            List<Integer> values = List.of(row.position(), row.played(), row.won(), row.drawn(), row.lost(),
                    row.goalsFor(), row.goalsAgainst(), row.difference(), row.points());
            List<Integer> existing = stored.get(internal);
            if (existing == null) {
                inserts.add(new Object[]{LEAGUE, SEASON, internal, row.position(), row.played(), row.won(), row.drawn(),
                        row.lost(), row.goalsFor(), row.goalsAgainst(), row.difference(), row.points()});
            } else if (!existing.equals(values)) {
                updates.add(new Object[]{row.position(), row.played(), row.won(), row.drawn(), row.lost(), row.goalsFor(),
                        row.goalsAgainst(), row.difference(), row.points(), LEAGUE, SEASON, internal});
            }
        }
        batch("""
                UPDATE standings SET position=?, played=?, won=?, drawn=?, lost=?, goals_for=?,
                  goals_against=?, goal_difference=?, points=? WHERE league_id=? AND season_year=? AND club_id=?
                """, updates);
        batch("""
                INSERT INTO standings (league_id, season_year, club_id, position, played, won, drawn, lost,
                  goals_for, goals_against, goal_difference, points) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, inserts);
    }

    private int[] batch(String sql, List<Object[]> rows) {
        return rows.isEmpty() ? new int[0] : jdbc.batchUpdate(sql, rows);
    }

    private void guardSeason() {
        int foreignTeams = jdbc.queryForObject("""
                SELECT COUNT(*) FROM season_clubs s LEFT JOIN football_data_teams m ON m.club_id=s.club_id
                WHERE s.league_id=? AND s.season_year=? AND m.club_id IS NULL
                """, Integer.class, LEAGUE, SEASON);
        int foreignFixtures = jdbc.queryForObject("""
                SELECT COUNT(*) FROM fixtures f LEFT JOIN football_data_fixtures m ON m.fixture_id=f.id
                WHERE f.league_id=? AND f.season_year=? AND m.fixture_id IS NULL
                """, Integer.class, LEAGUE, SEASON);
        int foreignStandings = jdbc.queryForObject("""
                SELECT COUNT(*) FROM standings s LEFT JOIN football_data_teams m ON m.club_id=s.club_id
                WHERE s.league_id=? AND s.season_year=? AND m.club_id IS NULL
                """, Integer.class, LEAGUE, SEASON);
        if (foreignTeams != 0 || foreignFixtures != 0 || foreignStandings != 0) {
            throw new IllegalStateException("Season 2026 already contains unmapped provider data; import refused");
        }
    }

    private static int internalId(int providerId) {
        if (providerId <= 0 || providerId >= ID_BASE) throw new IllegalArgumentException("Invalid provider ID");
        return ID_BASE + providerId;
    }

    private static void requireMapping(int actual, int expected) {
        if (actual != expected) throw new IllegalStateException("Unexpected football-data.org ID mapping");
    }

    private static String hash(String payload) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        Object value = rs.getObject(column);
        return value == null ? null : ((Number) value).intValue();
    }

    private record StoredFixture(int fixtureId, boolean inSeason, String kickoffUtc, String mappingStatus,
                                 Integer homeClubId, Integer awayClubId, Integer gameweek, LocalDate matchDate,
                                 String status, String providerStatus, Integer homeGoals, Integer awayGoals) { }

    public record Result(int teamsInserted, int fixturesInserted, int fixturesChanged,
                         int teams, int fixtures, int standings) {
        public Result(int teamsInserted, int fixturesInserted, int teams, int fixtures, int standings) {
            this(teamsInserted, fixturesInserted, fixturesInserted, teams, fixtures, standings);
        }
    }
}
