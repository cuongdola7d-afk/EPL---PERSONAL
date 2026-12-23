package com.premierhub.push;

import com.premierhub.push.PushRepository.EventDraft;
import com.premierhub.push.PushRepository.MatchState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 *   <li>First sighting of a match already in play or finished: baseline only, earlier goals are not announced.</li>
 *   <li>Score up: one GOAL event with the new score, even after a multi-goal jump.</li>
 *   <li>Score down: GOAL_CANCELLED only when two different FPL fetches agree (the later one strictly newer);
 *       null/missing scores are ignored.</li>
 *   <li>Kickoff: once, 30 minutes or less before the current kickoff time; postponed matches get nothing.</li>
 *   <li>Full time: when the "Chấm điểm" tab is OPEN, or after the configured wait ("Xem lại trận đấu"), with the
 *       newest final score; no GOAL/GOAL_CANCELLED once a read says the match is finished.</li>
 * </ul>
 */
@Component
public class PushEventDetector {
    private static final Logger log = LoggerFactory.getLogger(PushEventDetector.class);
    static final Duration KICKOFF_LEAD = Duration.ofMinutes(30);
    private static final Set<String> CALLED_OFF = Set.of("POSTPONED", "CANCELLED", "SUSPENDED");
    private static final Set<String> DB_FINISHED = Set.of("FINISHED", "AWARDED");
    private static final Set<String> DB_IN_PLAY = Set.of("LIVE", "IN_PLAY", "PAUSED", "EXTRA_TIME", "PENALTY_SHOOTOUT");

    private record Plan(MatchState state, List<EventDraft> events) { }

    private final PushSettings settings;
    private final PushRepository repository;
    private final PushEvents events;
    private final PushMatchSource source;
    private final PushRatingCheck ratings;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public PushEventDetector(PushSettings settings, PushRepository repository, PushEvents events, PushMatchSource source,
                             PushRatingCheck ratings, TransactionTemplate transactions,
                             @Qualifier("pushClock") Clock clock) {
        this.settings = settings;
        this.repository = repository;
        this.events = events;
        this.source = source;
        this.ratings = ratings;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** Run by {@link PushScheduling} on a push thread, not by {@code @Scheduled}. */
    public void scheduledTick() {
        if (!settings.enabled() || !running.compareAndSet(false, true)) return;
        try {
            Instant now = clock.instant();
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
                for (EventDraft draft : plan.events()) events.create(draft, m, now);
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
                    List.of());
        }
        if (inPlay(m) || liveScore(m)) {
            return new Plan(new MatchState(m.fixtureId(), "LIVE", liveScore(m) ? m.home() : null,
                    liveScore(m) ? m.away() : null, null, null, null, 1, null, null, false), List.of());
        }
        if (kickoffWindow(m, now)) {
            return new Plan(new MatchState(m.fixtureId(), "PRE", null, null, null, null, null, 1, m.kickoff(), null,
                    false), List.of(PushEvents.kickoff(m, now)));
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
        List<EventDraft> drafts = new ArrayList<>();

        if ("PRE".equals(status) && !finished(m) && !inPlay(m) && !liveScore(m) && kickoffWindow(m, now)
                && !m.kickoff().equals(kickoffNotifiedFor)) {
            drafts.add(PushEvents.kickoff(m, now));
            kickoffNotifiedFor = m.kickoff();
        }

        // Goals only while the match is in play: the read that says "finished" goes to the full-time branch.
        if (!"FT".equals(status) && !finished(m) && liveScore(m)) {
            int h = m.home(), a = m.away();
            if (home == null || away == null) {
                home = h; away = a; pendingHome = null; pendingAway = null; pendingFetchedAt = null; // baseline
            } else if (h == home && a == away) {
                pendingHome = null; pendingAway = null; pendingFetchedAt = null;
            } else if (h >= home && a >= away) {
                home = h; away = a; pendingHome = null; pendingAway = null; pendingFetchedAt = null;
                drafts.add(PushEvents.goal(m, false, h, a, seq, now));
            } else if (Objects.equals(pendingHome, h) && Objects.equals(pendingAway, a)) {
                // Same lower score again: confirm only if it comes from a later FPL fetch, not a re-read of the same one.
                if (pendingFetchedAt != null && fetchedAt != null && fetchedAt.isAfter(micros(pendingFetchedAt))) {
                    home = h; away = a; pendingHome = null; pendingAway = null; pendingFetchedAt = null;
                    drafts.add(PushEvents.goal(m, true, h, a, seq, now));
                }
            } else {
                // First lower read: park it with its fetch time and wait for a second fetch.
                pendingHome = h; pendingAway = a; pendingFetchedAt = fetchedAt;
            }
            status = "LIVE";
        } else if ("PRE".equals(status) && inPlay(m)) {
            status = "LIVE";
        }

        if (finished(m) && !"FT".equals(status)) {
            status = "FT";
            if (fullTimeAt == null) fullTimeAt = now;
            pendingHome = null; pendingAway = null; pendingFetchedAt = null;
        }
        if ("FT".equals(status) && !fullTimeDone && fullTimeAt != null) {
            // Until "Hết trận" is sent, keep the newest final score: live, else the finished fixture, else stored.
            if (liveScore(m)) {
                home = m.home(); away = m.away();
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
                s.seq(), kickoffNotifiedFor, fullTimeAt, fullTimeDone);
        if (next.equals(s)) return null;
        return new Plan(new MatchState(s.fixtureId(), status, home, away, pendingHome, pendingAway, pendingFetchedAt,
                seq, kickoffNotifiedFor, fullTimeAt, fullTimeDone), drafts);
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
