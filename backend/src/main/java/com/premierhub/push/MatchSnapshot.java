package com.premierhub.push;

import com.premierhub.live.LiveMatchState.GoalEvent;
import com.premierhub.live.LiveMatchState.PlayerEvent;

import java.time.Instant;
import java.util.List;

/**
 * One read of a 2026/27 match, merged from data the existing jobs already fetched: the fixtures table
 * (status, kickoff, final goals from football-data sync) and {@code LiveScoreService} (live FPL score).
 * Live score fields are null when the live job has no data for the match. {@code fetchedAt} is the time of the
 * last successful FPL read ({@code LiveScoreService.FetchedMatch}), not the time the content last changed.
 * {@code goals} and {@code redCards} come from the same live object as the score (null without live data).
 */
record MatchSnapshot(
        int fixtureId,
        int homeClubId,
        int awayClubId,
        String homeName,
        String awayName,
        Instant kickoff,
        String dbStatus,
        Integer dbHome,
        Integer dbAway,
        String liveStatus,
        Integer home,
        Integer away,
        Integer minute,
        Instant fetchedAt,
        List<GoalEvent> goals,
        List<PlayerEvent> redCards
) {
    /** A read without scorer or red card data. */
    MatchSnapshot(int fixtureId, int homeClubId, int awayClubId, String homeName, String awayName, Instant kickoff,
                  String dbStatus, Integer dbHome, Integer dbAway, String liveStatus, Integer home, Integer away,
                  Integer minute, Instant fetchedAt) {
        this(fixtureId, homeClubId, awayClubId, homeName, awayName, kickoff, dbStatus, dbHome, dbAway, liveStatus, home,
                away, minute, fetchedAt, null, null);
    }
}
