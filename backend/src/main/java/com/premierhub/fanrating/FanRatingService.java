package com.premierhub.fanrating;

import com.premierhub.fanrating.FanRatingData.BallotView;
import com.premierhub.fanrating.FanRatingData.ClubView;
import com.premierhub.fanrating.FanRatingData.FanPlayer;
import com.premierhub.fanrating.FanRatingData.FanView;
import com.premierhub.fanrating.FanRatingData.GapRow;
import com.premierhub.fanrating.FanRatingData.GapsView;
import com.premierhub.fanrating.FanRatingData.MatchView;
import com.premierhub.fanrating.FanRatingData.Rater;
import com.premierhub.fanrating.FanRatingData.ScoreInput;
import com.premierhub.fanrating.FanRatingData.ScoreView;
import com.premierhub.fanrating.FanRatingData.State;
import com.premierhub.fanrating.FanRatingRepository.Aggregate;
import com.premierhub.fanrating.FanRatingRepository.Fixture;
import com.premierhub.fanrating.FanRatingRepository.Minutes;
import com.premierhub.fanrating.FanRatingRepository.OwnScore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

@Service
public class FanRatingService {
    static final int MIN_MINUTES = 10;
    private static final BigDecimal MIN_SCORE = BigDecimal.ONE;
    private static final BigDecimal MAX_SCORE = BigDecimal.TEN;
    private static final BigDecimal TWO = BigDecimal.valueOf(2);
    private static final int GAP_LIMIT = 3;

    private final FanRatingSettings settings;
    private final FanRatingRepository repository;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public FanRatingService(FanRatingSettings settings, FanRatingRepository repository,
                            TransactionTemplate transactions, @Qualifier("fanRatingClock") Clock clock) {
        this.settings = settings;
        this.repository = repository;
        this.transactions = transactions;
        this.clock = clock;
    }

    public boolean enabled() { return settings.enabled(); }

    /**
     * Read-only rating-window state of a fixture for other features (Web Push waits for OPEN).
     * Empty when the feature is off or the fixture is unknown. Writes nothing.
     */
    public Optional<State> state(int fixtureId) {
        if (!settings.enabled()) return Optional.empty();
        return repository.fixture(fixtureId).map(fixture -> context(fixture).state());
    }

    /** Links this browser's guest ballots to the account (guest locked, then signed in). */
    void linkGuest(Rater rater) {
        if (rater.accountId() != null && rater.guestKey() != null) {
            repository.linkGuestBallots(rater.accountId(), rater.guestKey());
        }
    }

    // ---- API 1 ----

    MatchView match(int fixtureId, Rater rater) {
        if (!settings.enabled()) return MatchView.disabled();
        Fixture fixture = fixture(fixtureId);
        Context context = context(fixture);
        List<ClubView> clubs = new ArrayList<>();
        Map<Integer, OwnBallot> own = ownBallots(fixtureId, rater);
        boolean anyRevealed = context.state == State.CLOSED || !own.isEmpty();
        List<Aggregate> aggregates = anyRevealed ? repository.aggregates(fixtureId) : List.of();
        for (int clubId : List.of(fixture.homeClubId(), fixture.awayClubId())) {
            clubs.add(club(clubId, context, own.get(clubId), aggregates));
        }
        return new MatchView(true, context.state, context.closesAt, clubs);
    }

    // ---- API 2 ----

    /**
     * Validates and locks one ballot. A guest must already hold the guest cookie issued by API 1:
     * issuing a new key here would let two parallel or retried POSTs create two ballots.
     */
    ClubView submit(int fixtureId, int clubId, FanRatingData.BallotRequest request, Rater rater) {
        if (!settings.enabled()) throw new FanRatingException(409, "FAN_RATING_DISABLED");
        Fixture fixture = fixture(fixtureId);
        if (!fixture.plays(clubId)) throw new FanRatingException(400, "CLUB_NOT_IN_FIXTURE");
        List<ScoreInput> scores = validScores(request);
        Context context = context(fixture);
        if (context.state == State.NOT_OPEN) throw new FanRatingException(409, "NOT_OPEN");
        if (context.state == State.CLOSED) throw new FanRatingException(409, "CLOSED");
        Set<Integer> eligible = new HashSet<>(context.eligible.getOrDefault(clubId, List.of()));
        for (ScoreInput score : scores) {
            if (!eligible.contains(score.playerId())) throw new FanRatingException(400, "PLAYER_NOT_ELIGIBLE");
        }
        Long accountId = rater.accountId();
        if (accountId == null && rater.guestKey() == null) throw new FanRatingException(409, "GUEST_COOKIE_REQUIRED");
        String guestKey = accountId != null ? null : rater.guestKey();
        Rater owner = new Rater(accountId, guestKey);
        Instant now = clock.instant();
        try {
            transactions.executeWithoutResult(status ->
                    repository.insertBallot(fixtureId, clubId, accountId, guestKey, now, scores));
        } catch (DuplicateKeyException alreadyLocked) {
            // The unique key, not an earlier read, decides double clicks and parallel requests.
            throw new FanRatingException(409, "ALREADY_LOCKED", clubAfterLock(fixtureId, clubId, context, owner));
        }
        return clubAfterLock(fixtureId, clubId, context, owner);
    }

    private ClubView clubAfterLock(int fixtureId, int clubId, Context context, Rater owner) {
        Map<Integer, OwnBallot> own = ownBallots(fixtureId, owner);
        return club(clubId, context, own.get(clubId), repository.aggregates(fixtureId));
    }

    static List<ScoreInput> validScores(FanRatingData.BallotRequest request) {
        if (request == null || request.scores() == null || request.scores().isEmpty()) {
            throw new FanRatingException(400, "EMPTY_BALLOT");
        }
        if (request.scores().size() > 40) throw new FanRatingException(400, "PLAYER_NOT_ELIGIBLE");
        Set<Integer> seen = new HashSet<>();
        List<ScoreInput> scores = new ArrayList<>();
        for (ScoreInput score : request.scores()) {
            if (score == null || score.playerId() == null || score.score() == null) {
                throw new FanRatingException(400, "FAN_RATING_INPUT");
            }
            if (!validScore(score.score())) throw new FanRatingException(400, "INVALID_SCORE");
            if (!seen.add(score.playerId())) throw new FanRatingException(400, "DUPLICATE_PLAYER");
            scores.add(new ScoreInput(score.playerId(), score.score().setScale(1, RoundingMode.UNNECESSARY)));
        }
        return scores;
    }

    /** 1.0 to 10.0 in steps of 0.5. Checked here and again by the database CHECK constraint. */
    static boolean validScore(BigDecimal score) {
        return score != null && score.compareTo(MIN_SCORE) >= 0 && score.compareTo(MAX_SCORE) <= 0
                && score.multiply(TWO).stripTrailingZeros().scale() <= 0;
    }

    // ---- API 3 ----

    /** Public: the same whole-gameweek list for every caller, independent of who has locked what. */
    GapsView gaps(int gameweek) {
        if (!settings.enabled()) return new GapsView(false, gameweek, settings.minVotes(), List.of(), List.of());
        if (gameweek < 1 || gameweek > 38) throw new FanRatingException(400, "INVALID_GAMEWEEK");
        List<GapRow> rows = new ArrayList<>();
        for (var candidate : repository.gapCandidates(gameweek, settings.minVotes())) {
            BigDecimal fan = candidate.average().setScale(2, RoundingMode.HALF_UP);
            BigDecimal rating = candidate.rating().setScale(2, RoundingMode.HALF_UP);
            rows.add(new GapRow(candidate.playerId(), candidate.name(), candidate.clubId(), candidate.club(),
                    candidate.fixtureId(), fan, rating, fan.subtract(rating), candidate.count()));
        }
        Comparator<GapRow> tie = Comparator.comparing(GapRow::name).thenComparingInt(GapRow::playerId);
        List<GapRow> low = rows.stream().filter(row -> row.gap().signum() < 0)
                .sorted(Comparator.comparing(GapRow::gap).thenComparing(tie)).limit(GAP_LIMIT).toList();
        List<GapRow> high = rows.stream().filter(row -> row.gap().signum() > 0)
                .sorted(Comparator.comparing(GapRow::gap).reversed().thenComparing(tie)).limit(GAP_LIMIT).toList();
        return new GapsView(true, gameweek, settings.minVotes(), low, high);
    }

    // ---- shared ----

    private record OwnBallot(Instant lockedAt, List<ScoreView> scores) { }

    private record Context(State state, Instant closesAt, Map<Integer, List<Integer>> eligible) { }

    private Fixture fixture(int fixtureId) {
        return repository.fixture(fixtureId).orElseThrow(() -> new FanRatingException(404, "FIXTURE_NOT_FOUND"));
    }

    private Context context(Fixture fixture) {
        Instant closesAt = closesAt(fixture);
        Map<Integer, List<Integer>> eligible = new HashMap<>();
        boolean hasMinutes = false;
        List<Minutes> rows = repository.minutes(fixture.id());
        // Official numbers replace FPL provisional numbers for the whole fixture as soon as they exist.
        boolean official = rows.stream().anyMatch(Minutes::official);
        for (Minutes row : rows) {
            if (row.official() != official || row.minutes() == null) continue;
            hasMinutes = true;
            if (row.minutes() >= MIN_MINUTES) eligible.computeIfAbsent(row.clubId(), key -> new ArrayList<>()).add(row.playerId());
        }
        eligible.values().forEach(list -> list.sort(Integer::compare));
        State state;
        if (!"FINISHED".equals(fixture.status())) state = State.NOT_OPEN;
        else if (!clock.instant().isBefore(closesAt)) state = State.CLOSED;
        else state = hasMinutes ? State.OPEN : State.NOT_OPEN;
        return new Context(state, closesAt, eligible);
    }

    /**
     * Kickoff + window. Without a provider kickoff time, the end of the match date (UTC) is used as a
     * conservative kickoff, so the window is never shorter than configured.
     */
    Instant closesAt(Fixture fixture) {
        Instant kickoff = null;
        if (fixture.kickoffUtc() != null && fixture.kickoffUtc().contains("T")) {
            try { kickoff = Instant.parse(fixture.kickoffUtc()); }
            catch (DateTimeParseException invalid) { kickoff = null; }
        }
        if (kickoff == null) kickoff = fixture.matchDate().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        return kickoff.plus(settings.window());
    }

    private Map<Integer, OwnBallot> ownBallots(int fixtureId, Rater rater) {
        if (rater.anonymous()) return Map.of();
        Map<Integer, OwnBallot> result = new HashMap<>();
        for (OwnScore row : repository.ownScores(fixtureId, rater.accountId(), rater.guestKey())) {
            OwnBallot ballot = result.computeIfAbsent(row.clubId(), key -> new OwnBallot(row.lockedAt(), new ArrayList<>()));
            if (row.playerId() != null) ballot.scores().add(new ScoreView(row.playerId(), row.score().setScale(1, RoundingMode.UNNECESSARY)));
        }
        return result;
    }

    private ClubView club(int clubId, Context context, OwnBallot own, List<Aggregate> aggregates) {
        List<Integer> eligible = List.copyOf(context.eligible.getOrDefault(clubId, List.of()));
        BallotView ballot = own == null ? null : new BallotView(own.lockedAt(), List.copyOf(own.scores()));
        FanView fan = null;
        if (own != null || context.state == State.CLOSED) {
            Map<Integer, Aggregate> byPlayer = new HashMap<>();
            for (Aggregate aggregate : aggregates) {
                if (aggregate.clubId() == clubId) byPlayer.put(aggregate.playerId(), aggregate);
            }
            // Eligible players plus anyone already rated (official minutes may later drop a player below 10).
            Set<Integer> players = new TreeSet<>(eligible);
            players.addAll(byPlayer.keySet());
            List<FanPlayer> list = new ArrayList<>();
            for (int playerId : players) {
                Aggregate aggregate = byPlayer.get(playerId);
                int count = aggregate == null ? 0 : aggregate.count();
                BigDecimal average = count >= settings.minVotes()
                        ? aggregate.average().setScale(2, RoundingMode.HALF_UP) : null;
                list.add(new FanPlayer(playerId, average, count));
            }
            fan = new FanView(list);
        }
        return new ClubView(clubId, eligible, ballot, fan);
    }
}
