package com.premierhub.push;

import com.premierhub.dbidle.MatchWindowSchedule;
import com.premierhub.push.PushGoals.Card;
import com.premierhub.push.PushGoals.Goal;
import com.premierhub.push.PushRepository.EventDraft;
import com.premierhub.push.PushRepository.GoalEventRow;
import com.premierhub.push.PushRepository.MatchState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Turns match reads into push events. The processed state of each match lives in push_match_states;
 * every change is a conditional UPDATE on its sequence number in the same transaction as the events it
 * creates, so a restart or two instances running side by side during a deploy cannot create duplicates.
 *
 * <ul>
 *   <li>First sighting of a match already in play or finished: baseline only, earlier goals and red cards are not
 *       announced.</li>
 *   <li>Score up with scorer names (the live goal list agrees with the score): one GOAL event at once, even after a
 *       multi-goal jump. Without names: wait for one newer FPL fetch, at most 60 seconds, then send with names if
 *       they came, otherwise "Bàn thắng cho …!". Back to the old score meanwhile: nothing.</li>
 *   <li>Same score, other or completed scorer names (until "Hết trận" is created): the stored GOAL titles are fixed,
 *       nothing is sent again.</li>
 *   <li>Score down: GOAL_CANCELLED only when two different FPL fetches agree (the later one strictly newer);
 *       null/missing scores are ignored.</li>
 *   <li>Red card: one RED_CARD per player per match, never after full time; created before a goal of the same read.</li>
 *   <li>Kickoff: once, 30 minutes or less before the current kickoff time; postponed matches get nothing.</li>
 *   <li>Full time: when the "Chấm điểm" tab is OPEN, or after the configured wait ("Xem lại trận đấu"), with the
 *       newest final score; no GOAL/GOAL_CANCELLED/RED_CARD once a read says the match is finished.</li>
 * </ul>
 */
@Component
public class PushEventDetector {
    private static final Logger log = LoggerFactory.getLogger(PushEventDetector.class);
    static final Duration KICKOFF_LEAD = Duration.ofMinutes(30);
    /** Longest wait for scorer names after a score increase. */
    static final Duration NAME_WAIT = Duration.ofSeconds(60);
    private static final Set<String> CALLED_OFF = Set.of("POSTPONED", "CANCELLED", "SUSPENDED");
    private static final Set<String> DB_FINISHED = Set.of("FINISHED", "AWARDED");
    private static final Set<String> DB_IN_PLAY = Set.of("LIVE", "IN_PLAY", "PAUSED", "EXTRA_TIME", "PENALTY_SHOOTOUT");

    /** Events in creation order (a later one is the newer); renames of stored GOAL titles; freeze after a cancel. */
    private record Plan(MatchState state, List<EventDraft> events, Map<String, Goal> renames, boolean freezeGoals) { }

    private final PushSettings settings;
    private final PushRepository repository;
    private final PushEvents events;
    private final PushMatchSource source;
    private final PushRatingCheck ratings;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final MatchWindowSchedule schedule;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public PushEventDetector(PushSettings settings, PushRepository repository, PushEvents events, PushMatchSource source,
                             PushRatingCheck ratings, TransactionTemplate transactions,
                             @Qualifier("pushClock") Clock clock) {
        this(settings, repository, events, source, ratings, transactions, clock, MatchWindowSchedule.alwaysOpen());
    }

    @Autowired
    public PushEventDetector(PushSettings settings, PushRepository repository, PushEvents events, PushMatchSource source,
                             PushRatingCheck ratings, TransactionTemplate transactions,
                             @Qualifier("pushClock") Clock clock, MatchWindowSchedule schedule) {
        this.settings = settings;
        this.repository = repository;
        this.events = events;
        this.source = source;
        this.ratings = ratings;
        this.transactions = transactions;
        this.clock = clock;
        this.schedule = schedule;
    }

    /**
     * Run by {@link PushScheduling} on a push thread, not by {@code @Scheduled}. Reads the database only in a match
     * window (kickoff - 40 minutes to kickoff + 3 h 30, longer while a match is not finished), which covers
     * "Sắp đá" (30 minutes before) and "Hết trận" (at most 15 minutes after full time).
     */
    public void scheduledTick() {
        if (!settings.enabled() || !running.compareAndSet(false, true)) return;
        try {
            Instant now = clock.instant();
            if (!schedule.inMatchWindow(now)) return;
            process(source.snapshots(now), now);
        } catch (RuntimeException failure) {
            log.warn("Push event detection failed: {}", failure.getClass().getSimpleName());
        } finally {
            running.set(false);
        }
    }

    /**
     * Processes one read of every match; returns the number of events created. All states are read with one
     * plain statement and the next state is computed without a lock; only a match whose state would change opens
     * a transaction, locks its row and computes again from the locked row.
     */
    int process(List<MatchSnapshot> snapshots, Instant now) {
        if (snapshots.isEmpty()) return 0;
        Map<Integer, MatchState> states;
        try {
            states = repository.states(snapshots.stream().map(MatchSnapshot::fixtureId).toList());
        } catch (DataAccessException failure) {
            log.warn("Push detection could not read match states: {}", failure.getClass().getSimpleName());
            return 0;
        }
        int created = 0;
        for (MatchSnapshot snapshot : snapshots) {
            MatchState known = states.get(snapshot.fixtureId());
            if (plan(known, snapshot, now) == null) continue; // nothing new: no transaction, no lock
            created += processOne(snapshot, now);
        }
        return created;
    }

    int processOne(MatchSnapshot m, Instant now) {
        try {
            Integer created = transactions.execute(status -> {
                Optional<MatchState> current = repository.lockState(m.fixtureId());
                Plan plan = plan(current.orElse(null), m, now); // again, from the row we now hold
                if (plan == null) return 0;
                if (current.isEmpty()) {
                    repository.insertState(plan.state(), now); // a parallel first sighting fails here (unique key)
                } else if (!repository.updateState(plan.state(), current.get().seq(), now)) {
                    status.setRollbackOnly(); // another writer advanced the sequence first
                    return 0;
                }
                if (plan.freezeGoals()) repository.freezeGoals(m.fixtureId());
                if (!plan.renames().isEmpty()) rename(m, plan.renames());
                for (int i = 0; i < plan.events().size(); i++) {
                    // One microsecond apart (DATETIME(6) keeps it): a later event of the same read is the newer one.
                    events.create(plan.events().get(i), m, now, now.plus(i, ChronoUnit.MICROS));
                }
                return plan.events().size();
            });
            return created == null ? 0 : created;
        } catch (DuplicateKeyException parallelWriter) {
            return 0;
        } catch (DataAccessException failure) {
            log.warn("Push detection skipped fixture {}: {}", m.fixtureId(), failure.getClass().getSimpleName());
            return 0;
        }
    }

    /** Fixes the titles of GOAL events already created; nothing is sent again. */
    private void rename(MatchSnapshot m, Map<String, Goal> renames) {
        for (GoalEventRow row : repository.renamableGoals(m.fixtureId())) {
            List<Goal> before = PushGoals.decode(row.scorers());
            List<Goal> after = before.stream().map(g -> renames.getOrDefault(g.id(), g)).toList();
            if (after.equals(before)) continue;
            repository.renameGoal(row.id(), PushGoals.title(after, m.homeName(), m.awayName()), PushGoals.encode(after));
            log.info("PUSH_RENAME event={} fixture={} who={}", row.id(), m.fixtureId(), PushGoals.who(after));
        }
    }

    /** The state change (and its events) for one read, or null when nothing changes. Pure: no writes. */
    private Plan plan(MatchState current, MatchSnapshot m, Instant now) {
        return current == null ? firstSighting(m, now) : next(current, m, now);
    }

    private Plan firstSighting(MatchSnapshot m, Instant now) {
        if (CALLED_OFF.contains(m.dbStatus())) return null;
        if (finished(m)) {
            Integer home = liveScore(m) ? m.home() : m.dbHome();
            Integer away = liveScore(m) ? m.away() : m.dbAway();
            return new Plan(new MatchState(m.fixtureId(), "FT", home, away, null, null, null, 1, null, now, true),
                    List.of(), Map.of(), false);
        }
        if (inPlay(m) || liveScore(m)) {
            boolean live = liveScore(m);
            return new Plan(new MatchState(m.fixtureId(), "LIVE", live ? m.home() : null, live ? m.away() : null,
                    null, null, null, 1, null, null, false,
                    live ? PushGoals.encode(baseline(m)) : null, null, null, null, null,
                    live ? PushGoals.encodeCards(PushGoals.cardsFromLive(m.redCards())) : null), List.of(), Map.of(), false);
        }
        if (kickoffWindow(m, now)) {
            return new Plan(new MatchState(m.fixtureId(), "PRE", null, null, null, null, null, 1, m.kickoff(), null,
                    false), List.of(PushEvents.kickoff(m, now)), Map.of(), false);
        }
        return null;
    }

    private Plan next(MatchState s, MatchSnapshot m, Instant now) {
        if (CALLED_OFF.contains(m.dbStatus())) return null;
        long seq = s.seq() + 1;
        String status = s.status();
        Integer home = s.home(), away = s.away(), pendingHome = s.pendingHome(), pendingAway = s.pendingAway();
        Instant pendingFetchedAt = s.pendingFetchedAt();
        // DATETIME(6) keeps microseconds (rounding the rest) while Linux clocks have nanoseconds: compare and store
        // at microsecond precision, or a re-read of the same fetch could look newer than its stored copy.
        Instant fetchedAt = micros(m.fetchedAt());
        Instant kickoffNotifiedFor = s.kickoffNotifiedFor(), fullTimeAt = s.fullTimeAt();
        boolean fullTimeDone = s.fullTimeDone();
        String goalsSeen = s.goalsSeen(), redSeen = s.redCardsSeen();
        Integer waitHome = s.goalWaitHome(), waitAway = s.goalWaitAway();
        Instant waitSince = s.goalWaitSince(), waitFetchedAt = s.goalWaitFetchedAt();
        List<EventDraft> drafts = new ArrayList<>();
        Map<String, Goal> renames = Map.of();
        boolean freeze = false;

        if ("PRE".equals(status) && !finished(m) && !inPlay(m) && !liveScore(m) && kickoffWindow(m, now)
                && !m.kickoff().equals(kickoffNotifiedFor)) {
            drafts.add(PushEvents.kickoff(m, now));
            kickoffNotifiedFor = m.kickoff();
        }

        // Goals and red cards only while the match is in play: the read that says "finished" goes to full time.
        if (!"FT".equals(status) && !finished(m) && liveScore(m)) {
            int h = m.home(), a = m.away();
            List<Goal> current = PushGoals.fromLive(m.goals());
            boolean valid = PushGoals.matches(current, h, a);

            // Red cards first, so a goal of the same read is the newer event and is never dropped as older.
            List<Card> cards = PushGoals.cardsFromLive(m.redCards());
            List<Card> shown = PushGoals.decodeCards(redSeen);
            if (shown == null) {
                redSeen = PushGoals.encodeCards(cards); // baseline: earlier cards are not announced
            } else {
                Set<String> known = new HashSet<>();
                for (Card c : shown) known.add(c.id());
                List<Card> fresh = cards.stream().filter(c -> !known.contains(c.id())).toList();
                if (!fresh.isEmpty()) {
                    drafts.add(PushEvents.redCard(m, fresh, h, a, seq, now));
                    List<Card> all = new ArrayList<>(shown);
                    all.addAll(fresh);
                    redSeen = PushGoals.encodeCards(PushGoals.decodeCards(PushGoals.encodeCards(all))); // never shrinks
                }
            }

            if (home == null || away == null) {
                home = h; away = a; pendingHome = null; pendingAway = null; pendingFetchedAt = null; // baseline
                waitHome = null; waitAway = null; waitSince = null; waitFetchedAt = null;
                goalsSeen = PushGoals.encode(valid ? current : PushGoals.normalize(List.of(), h, a));
            } else {
                List<Goal> seen = seen(goalsSeen, home, away);
                if (h == home && a == away) {
                    pendingHome = null; pendingAway = null; pendingFetchedAt = null;
                    waitHome = null; waitAway = null; waitSince = null; waitFetchedAt = null; // back as before: nothing
                    if (valid && !fullTimeDone && !PushGoals.sameGoals(seen, current)) {
                        renames = PushGoals.revision(seen, current);
                        goalsSeen = PushGoals.encode(current);
                    }
                } else if (h >= home && a >= away) {
                    pendingHome = null; pendingAway = null; pendingFetchedAt = null;
                    Optional<List<Goal>> named = valid ? PushGoals.newGoals(seen, current, h - home, a - away)
                            : Optional.empty();
                    boolean waiting = waitSince != null;
                    boolean newerFetch = waiting && fetchedAt != null
                            && (waitFetchedAt == null || fetchedAt.isAfter(micros(waitFetchedAt)));
                    boolean timedOut = waiting && !now.isBefore(waitSince.plus(NAME_WAIT));
                    if (named.isPresent() || newerFetch || timedOut) {
                        List<Goal> scorers = named.isPresent() ? named.get()
                                : PushGoals.placeholders(seen, h - home, a - away);
                        drafts.add(PushEvents.goal(m, scorers, h, a, seq, now));
                        goalsSeen = PushGoals.encode(named.isPresent() ? current
                                : PushGoals.normalize(concat(seen, scorers), h, a));
                        home = h; away = a;
                        waitHome = null; waitAway = null; waitSince = null; waitFetchedAt = null;
                    } else if (!waiting) {
                        waitSince = now; waitFetchedAt = fetchedAt; waitHome = h; waitAway = a; // wait for the names
                    } else {
                        waitHome = h; waitAway = a; // a further goal meanwhile: still one message
                    }
                } else {
                    waitHome = null; waitAway = null; waitSince = null; waitFetchedAt = null;
                    if (Objects.equals(pendingHome, h) && Objects.equals(pendingAway, a)) {
                        // Same lower score again: confirm only if it comes from a later FPL fetch, not a re-read.
                        if (pendingFetchedAt != null && fetchedAt != null && fetchedAt.isAfter(micros(pendingFetchedAt))) {
                            drafts.add(PushEvents.cancelled(m, h, a, seq, now));
                            goalsSeen = PushGoals.encode(valid ? current : PushGoals.normalize(seen, h, a));
                            freeze = true;
                            home = h; away = a; pendingHome = null; pendingAway = null; pendingFetchedAt = null;
                        }
                    } else {
                        // First lower read: park it with its fetch time and wait for a second fetch.
                        pendingHome = h; pendingAway = a; pendingFetchedAt = fetchedAt;
                    }
                }
            }
            status = "LIVE";
        } else if ("PRE".equals(status) && inPlay(m)) {
            status = "LIVE";
        }

        // No live data at all (fetches failing, live job restarted): the waiting goal goes out after 60 seconds.
        if (waitSince != null && !"FT".equals(status) && !finished(m) && !liveScore(m) && home != null && away != null
                && waitHome != null && waitAway != null && waitHome >= home && waitAway >= away
                && !now.isBefore(waitSince.plus(NAME_WAIT))) {
            List<Goal> seen = seen(goalsSeen, home, away);
            List<Goal> scorers = PushGoals.placeholders(seen, waitHome - home, waitAway - away);
            drafts.add(PushEvents.goal(m, scorers, waitHome, waitAway, seq, now));
            goalsSeen = PushGoals.encode(PushGoals.normalize(concat(seen, scorers), waitHome, waitAway));
            home = waitHome; away = waitAway;
            waitHome = null; waitAway = null; waitSince = null; waitFetchedAt = null;
        }

        if (finished(m) && !"FT".equals(status)) {
            status = "FT";
            if (fullTimeAt == null) fullTimeAt = now;
            pendingHome = null; pendingAway = null; pendingFetchedAt = null;
            // A goal still waiting for names is dropped: "Hết trận" carries the score.
            waitHome = null; waitAway = null; waitSince = null; waitFetchedAt = null;
        }
        if ("FT".equals(status) && !fullTimeDone && fullTimeAt != null) {
            // Until "Hết trận" is sent, keep the newest final score: live, else the finished fixture, else stored.
            if (liveScore(m)) {
                int h = m.home(), a = m.away();
                List<Goal> current = PushGoals.fromLive(m.goals());
                boolean valid = PushGoals.matches(current, h, a);
                if (home != null && away != null && h == home && a == away) {
                    List<Goal> seen = seen(goalsSeen, home, away);
                    if (valid && !PushGoals.sameGoals(seen, current)) {
                        renames = PushGoals.revision(seen, current);
                        goalsSeen = PushGoals.encode(current);
                    }
                } else if (goalsSeen != null) {
                    goalsSeen = PushGoals.encode(valid ? current : PushGoals.normalize(seen(goalsSeen, 0, 0), h, a));
                }
                home = h; away = a;
            } else if (DB_FINISHED.contains(m.dbStatus()) && m.dbHome() != null && m.dbAway() != null) {
                home = m.dbHome(); away = m.dbAway();
            }
            if (!now.isBefore(fullTimeAt.plus(PushEvents.FULL_TIME_DEADLINE)) || home == null || away == null) {
                fullTimeDone = true; // too late, or no score to show: never send late
            } else {
                boolean open = ratings.open(m.fixtureId());
                if (open || !now.isBefore(fullTimeAt.plus(settings.fullTimeWait()))) {
                    drafts.add(PushEvents.fullTime(m, home, away, open, fullTimeAt));
                    fullTimeDone = true;
                }
            }
        }

        MatchState next = new MatchState(s.fixtureId(), status, home, away, pendingHome, pendingAway, pendingFetchedAt,
                s.seq(), kickoffNotifiedFor, fullTimeAt, fullTimeDone, goalsSeen, waitHome, waitAway, waitSince,
                micros(waitFetchedAt), redSeen);
        if (next.equals(s)) return null;
        return new Plan(new MatchState(s.fixtureId(), status, home, away, pendingHome, pendingAway, pendingFetchedAt,
                seq, kickoffNotifiedFor, fullTimeAt, fullTimeDone, goalsSeen, waitHome, waitAway, waitSince,
                micros(waitFetchedAt), redSeen), drafts, renames, freeze);
    }

    /** Goals of the first live read: named ones when the list agrees with the score, else unknown. */
    private static List<Goal> baseline(MatchSnapshot m) {
        List<Goal> current = PushGoals.fromLive(m.goals());
        return PushGoals.matches(current, m.home(), m.away()) ? current : PushGoals.normalize(List.of(), m.home(), m.away());
    }

    /** The handled goals, always exactly {@code home}/{@code away} per side. */
    private static List<Goal> seen(String goalsSeen, int home, int away) {
        List<Goal> decoded = PushGoals.decode(goalsSeen);
        return PushGoals.normalize(decoded == null ? List.of() : decoded, home, away);
    }

    private static List<Goal> concat(List<Goal> a, List<Goal> b) {
        List<Goal> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }

    private static Instant micros(Instant instant) {
        return instant == null ? null : instant.truncatedTo(ChronoUnit.MICROS);
    }

    private static boolean finished(MatchSnapshot m) {
        return "FT".equals(m.liveStatus()) || DB_FINISHED.contains(m.dbStatus());
    }

    private static boolean inPlay(MatchSnapshot m) {
        return "LIVE".equals(m.liveStatus()) || DB_IN_PLAY.contains(m.dbStatus());
    }

    /** Live score from LiveScoreService; both sides must be present (null means "no data", never 0). */
    private static boolean liveScore(MatchSnapshot m) {
        return m.liveStatus() != null && !"PRE".equals(m.liveStatus()) && m.home() != null && m.away() != null;
    }

    private static boolean kickoffWindow(MatchSnapshot m, Instant now) {
        return m.kickoff() != null && !now.isBefore(m.kickoff().minus(KICKOFF_LEAD)) && now.isBefore(m.kickoff());
    }
}
