package com.premierhub.push;

import com.premierhub.push.PushGoals.Card;
import com.premierhub.push.PushGoals.Goal;
import com.premierhub.push.PushRepository.EventDraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/**
 * Builds notification texts and stores an event with its deliveries. Must run inside the caller's
 * transaction so that the event, its deliveries and the match-state change commit together.
 */
@Component
class PushEvents {
    private static final Logger log = LoggerFactory.getLogger(PushEvents.class);
    static final Duration GOAL_DEADLINE = Duration.ofMinutes(10);
    static final Duration FULL_TIME_DEADLINE = Duration.ofHours(3);
    static final Duration TEST_DEADLINE = Duration.ofMinutes(10);
    private static final String DASH = " \u2013 ";

    private final PushSettings settings;
    private final PushRepository repository;
    private final PushQueueSignal queue;

    PushEvents(PushSettings settings, PushRepository repository, PushQueueSignal queue) {
        this.settings = settings;
        this.repository = repository;
        this.queue = queue;
    }

    // ---- drafts ----

    static EventDraft kickoff(MatchSnapshot m, Instant now) {
        long minutes = Math.max(1, (Duration.between(now, m.kickoff()).toSeconds() + 59) / 60);
        return new EventDraft(m.fixtureId(), "KICKOFF", null, null, null, names(m),
                minutes + " phút nữa", url(m.fixtureId(), false), tag(m.fixtureId()), "normal",
                "KICKOFF:" + m.fixtureId() + ":" + m.kickoff().getEpochSecond(), m.fetchedAt(), m.kickoff(), null, "-");
    }

    /** "Bàn thắng! Bruno Fernandes ghi bàn" or "Bàn thắng cho Man Utd!"; body "Man Utd 1 – 0 Nottingham Forest · 24’". */
    static EventDraft goal(MatchSnapshot m, List<Goal> scorers, int home, int away, long seq, Instant now) {
        Integer minute = minute(m);
        return new EventDraft(m.fixtureId(), "GOAL", home, away, minute, PushGoals.title(scorers, m.homeName(), m.awayName()),
                PushGoals.scoreLine(m.homeName(), m.awayName(), home, away, minute), url(m.fixtureId(), false),
                tag(m.fixtureId()), "high", "GOAL:" + m.fixtureId() + ":" + seq, m.fetchedAt(), now.plus(GOAL_DEADLINE),
                PushGoals.encode(scorers), PushGoals.who(scorers));
    }

    static EventDraft cancelled(MatchSnapshot m, int home, int away, long seq, Instant now) {
        Integer minute = minute(m);
        return new EventDraft(m.fixtureId(), "GOAL_CANCELLED", home, away, minute, "Bàn thắng bị hủy",
                PushGoals.scoreLine(m.homeName(), m.awayName(), home, away, minute), url(m.fixtureId(), false),
                tag(m.fixtureId()), "high", "GOAL_CANCELLED:" + m.fixtureId() + ":" + seq, m.fetchedAt(),
                now.plus(GOAL_DEADLINE), null, "-");
    }

    /** "Thẻ đỏ! Murillo" or "Thẻ đỏ cho Nottingham Forest!"; body with the score at that read. */
    static EventDraft redCard(MatchSnapshot m, List<Card> cards, Integer home, Integer away, long seq, Instant now) {
        Integer minute = minute(m);
        String body = home == null || away == null
                ? names(m) + (minute == null ? "" : " \u00b7 " + minute + "\u2019")
                : PushGoals.scoreLine(m.homeName(), m.awayName(), home, away, minute);
        return new EventDraft(m.fixtureId(), "RED_CARD", home, away, minute,
                PushGoals.redCardTitle(cards, m.homeName(), m.awayName()), body, url(m.fixtureId(), false),
                tag(m.fixtureId()), "high", "RED_CARD:" + m.fixtureId() + ":" + seq, m.fetchedAt(), now.plus(GOAL_DEADLINE),
                null, PushGoals.whoCards(cards));
    }

    static EventDraft fullTime(MatchSnapshot m, int home, int away, boolean ratingOpen, Instant fullTimeAt) {
        return new EventDraft(m.fixtureId(), "FULL_TIME", home, away, null,
                "Hết trận: " + PushGoals.scoreLine(m.homeName(), m.awayName(), home, away, null),
                ratingOpen ? "Bạn chấm mấy điểm?" : "Xem lại trận đấu", url(m.fixtureId(), ratingOpen),
                tag(m.fixtureId()), "normal", "FULL_TIME:" + m.fixtureId(), m.fetchedAt(),
                fullTimeAt.plus(FULL_TIME_DEADLINE), null, "-");
    }

    static String url(int fixtureId, boolean ratingTab) {
        return "/#matches/" + fixtureId + "?season=" + PushRepository.SEASON_YEAR + (ratingTab ? "&tab=fan" : "");
    }

    /** One notification slot per match on a device: same tag (and Topic header) for every event of a match. */
    static String tag(int fixtureId) { return "match-" + fixtureId; }

    private static String names(MatchSnapshot m) {
        return PushClubNames.shortName(m.homeName()) + DASH + PushClubNames.shortName(m.awayName());
    }

    private static Integer minute(MatchSnapshot m) {
        return m.minute() != null && m.minute() > 0 ? m.minute() : null;
    }

    // ---- storage ----

    /**
     * Stores a match event and fans it out with one INSERT ... SELECT. Returns the recipient count.
     * {@code createdAt} orders events of one read: a later one is the newer for the "older never replaces newer" rule.
     */
    int create(EventDraft draft, MatchSnapshot m, Instant now, Instant createdAt) {
        long eventId = repository.insertEvent(draft, createdAt, settings.dryRun());
        boolean night = settings.isNight(LocalTime.ofInstant(now, PushSettings.VIETNAM));
        int recipients = repository.insertMatchDeliveries(eventId, m.fixtureId(), m.homeClubId(), m.awayClubId(),
                preference(draft.type()), night, now);
        repository.setRecipients(eventId, recipients);
        if (recipients > 0) queue.raiseAfterCommit(); // the sender looks at once, after the rows are committed
        Long delayMs = draft.dataFetchedAt() == null ? null : Duration.between(draft.dataFetchedAt(), now).toMillis();
        log.info("PUSH_EVENT type={} fixture={} score={} minute={} who={} delayMs={} recipients={} night={} dryRun={}",
                draft.type(), draft.fixtureId(), draft.home() == null ? "-" : draft.home() + "-" + draft.away(),
                draft.minute() == null ? "-" : draft.minute(), draft.who(), delayMs == null ? "-" : delayMs, recipients,
                night, settings.dryRun());
        return recipients;
    }

    int create(EventDraft draft, MatchSnapshot m, Instant now) {
        return create(draft, m, now, now);
    }

    /** POST /api/push/test: one delivery to one device, independent of matches and the night window. */
    void createTest(long deviceId, Instant now) {
        EventDraft draft = new EventDraft(null, "TEST", null, null, null, "PrismaXI",
                "Thông báo thử: thiết bị này đã nhận được thông báo.", "/", "prismaxi-test", "normal",
                "TEST:" + deviceId + ":" + UUID.randomUUID(), null, now.plus(TEST_DEADLINE), null, "-");
        long eventId = repository.insertEvent(draft, now, settings.dryRun());
        repository.setRecipients(eventId, repository.insertDeviceDelivery(eventId, deviceId, now));
        queue.raiseAfterCommit();
        log.info("PUSH_EVENT type=TEST recipients=1 dryRun={}", settings.dryRun());
    }

    private static String preference(String type) {
        return switch (type) {
            case "KICKOFF" -> "kickoff_enabled";
            case "GOAL", "GOAL_CANCELLED" -> "goals_enabled";
            case "RED_CARD" -> "red_cards_enabled";
            case "FULL_TIME" -> "full_time_enabled";
            default -> throw new IllegalArgumentException("No preference for " + type);
        };
    }
}
