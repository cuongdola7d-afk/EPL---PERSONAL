package com.premierhub.fanrating;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** JSON views of the fan rating API. Scores are BigDecimal so 7.5 stays exactly 7.5. */
public final class FanRatingData {
    private FanRatingData() { }

    public enum State { NOT_OPEN, OPEN, CLOSED }

    public record MatchView(boolean enabled, State state, Instant closesAt, List<ClubView> clubs) {
        static MatchView disabled() { return new MatchView(false, null, null, List.of()); }
    }

    public record ClubView(int clubId, List<Integer> playerIds, BallotView myBallot, FanView fan) { }

    public record BallotView(Instant lockedAt, List<ScoreView> scores) { }

    public record ScoreView(int playerId, BigDecimal score) { }

    /** average is null until count reaches the configured minimum. */
    public record FanView(List<FanPlayer> players) { }

    public record FanPlayer(int playerId, BigDecimal average, int count) { }

    public record BallotRequest(List<ScoreInput> scores) { }

    public record ScoreInput(Integer playerId, BigDecimal score) { }

    public record GapsView(boolean enabled, int gameweek, int minVotes, List<GapRow> low, List<GapRow> high) { }

    public record GapRow(int playerId, String name, int clubId, String club, int fixtureId,
                         BigDecimal fan, BigDecimal sofascore, BigDecimal gap, int count) { }

    /** Who is rating: a signed-in account, a guest browser, both (guest cookie before login) or nobody yet. */
    record Rater(Long accountId, String guestKey) {
        boolean anonymous() { return accountId == null && guestKey == null; }
    }
}
