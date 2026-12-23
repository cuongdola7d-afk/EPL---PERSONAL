package com.premierhub.push;

import com.premierhub.live.LiveMatchState;
import com.premierhub.live.LiveScoreService;
import com.premierhub.live.LiveScoreService.FetchedMatch;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads matches around "now" without any new call to FPL or football-data: only the fixtures table
 * (kept up to date by the existing sync jobs) and the in-memory state of {@link LiveScoreService}.
 */
@Component
class PushMatchSource {
    private final JdbcTemplate jdbc;
    private final ObjectProvider<LiveScoreService> liveScores;

    PushMatchSource(JdbcTemplate jdbc, ObjectProvider<LiveScoreService> liveScores) {
        this.jdbc = jdbc;
        this.liveScores = liveScores;
    }

    List<MatchSnapshot> snapshots(Instant now) {
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        Map<Integer, FetchedMatch> live = new HashMap<>();
        LiveScoreService service = liveScores.getIfAvailable();
        if (service != null) {
            // State and fetch time come from one immutable object: a fetch landing mid-read cannot mix them.
            for (FetchedMatch match : service.currentMatchesWithFetchTime()) live.put(match.state().fixtureId(), match);
        }
        List<MatchSnapshot> result = new ArrayList<>();
        jdbc.query("SELECT f.id, f.home_club_id, f.away_club_id, hc.name, ac.name, f.status, f.home_goals, f.away_goals, "
                + "p.kickoff_utc FROM fixtures f JOIN clubs hc ON hc.id = f.home_club_id JOIN clubs ac ON ac.id = f.away_club_id "
                + "LEFT JOIN football_data_fixtures p ON p.fixture_id = f.id "
                + "WHERE f.league_id = ? AND f.season_year = ? AND f.match_date BETWEEN ? AND ?", rs -> {
                    int id = rs.getInt(1);
                    Integer dbHome = (Integer) rs.getObject(7, Integer.class);
                    Integer dbAway = (Integer) rs.getObject(8, Integer.class);
                    FetchedMatch fetched = live.get(id);
                    LiveMatchState state = fetched == null ? null : fetched.state();
                    result.add(new MatchSnapshot(id, rs.getInt(2), rs.getInt(3), rs.getString(4), rs.getString(5),
                            parse(rs.getString(9)), rs.getString(6), dbHome, dbAway,
                            state == null ? null : state.status(),
                            state == null ? null : state.homeScore(),
                            state == null ? null : state.awayScore(),
                            state == null ? null : state.minute(),
                            fetched == null ? null : fetched.fetchedAt(),
                            state == null ? null : state.goals(),
                            state == null ? null : state.redCards()));
                }, PushRepository.LEAGUE_ID, PushRepository.SEASON_YEAR,
                Date.valueOf(today.minusDays(1)), Date.valueOf(today.plusDays(1)));
        return result;
    }

    private static Instant parse(String kickoff) {
        if (kickoff == null || !kickoff.contains("T")) return null;
        try {
            return Instant.parse(kickoff);
        } catch (DateTimeParseException invalid) {
            return null;
        }
    }
}
