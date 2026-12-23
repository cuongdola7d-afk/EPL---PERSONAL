package com.premierhub.push;

import java.time.Instant;

/**
 * One read of a 2026/27 match, merged from data the existing jobs already fetched: the fixtures table
 * (status, kickoff, final goals from football-data sync) and {@code LiveScoreService} (live FPL score).
 * Live score fields are null when the live job has no data for the match. {@code fetchedAt} is the time of the
 * last successful FPL read ({@code LiveScoreService.lastFetchedAt}), not the time the content last changed.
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
        Instant fetchedAt
) { }
