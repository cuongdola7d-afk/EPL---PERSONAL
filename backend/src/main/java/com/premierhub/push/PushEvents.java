package com.premierhub.push;

import com.premierhub.push.PushRepository.EventDraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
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

    PushEvents(PushSettings settings, PushRepository repository) {
        this.settings = settings;
        this.repository = repository;
    }

    // ---- drafts ----

    static EventDraft kickoff(MatchSnapshot m, Instant now) {
        long minutes = Math.max(1, (Duration.between(now, m.kickoff()).toSeconds() + 59) / 60);
        return new EventDraft(m.fixtureId(), "KICKOFF", null, null, null, names(m, null, null),
                minutes + " phút nữa", url(m.fixtureId(), false), tag(m.fixtureId()), "normal",
                "KICKOFF:" + m.fixtureId() + ":" + m.kickoff().getEpochSecond(), m.fetchedAt(), m.kickoff());
    }

    static EventDraft goal(MatchSnapshot m, boolean cancelled, int home, int away, long seq, Instant now) {
        String type = cancelled ? "GOAL_CANCELLED" : "GOAL";
        String title = (cancelled ? "Bàn thắng bị hủy: " : "Bàn thắng! ") + names(m, home, away);
        Integer minute = m.minute() != null && m.minute() > 0 ? m.minute() : null;
        String body = minute != null ? "Phút " + minute : (cancelled ? "Trọng tài vừa hủy bàn thắng" : "Vừa có bàn thắng");
        return new EventDraft(m.fixtureId(), type, home, away, minute, title, body, url(m.fixtureId(), false),
                tag(m.fixtureId()), "high", type + ":" + m.fixtureId() + ":" + seq, m.fetchedAt(), now.plus(GOAL_DEADLINE));
    }

    static EventDraft fullTime(MatchSnapshot m, int home, int away, boolean ratingOpen, Instant fullTimeAt) {
        return new EventDraft(m.fixtureId(), "FULL_TIME", home, away, null, "Hết trận: " + names(m, home, away),
                ratingOpen ? "Bạn chấm mấy điểm?" : "Xem lại trận đấu", url(m.fixtureId(), ratingOpen),
                tag(m.fixtureId()), "normal", "FULL_TIME:" + m.fixtureId(), m.fetchedAt(),
                fullTimeAt.plus(FULL_TIME_DEADLINE));
    }

    static String url(int fixtureId, boolean ratingTab) {
        return "/#matches/" + fixtureId + "?season=" + PushRepository.SEASON_YEAR + (ratingTab ? "&tab=fan" : "");
    }

    /** One notification slot per match on a device: same tag (and Topic header) for every event of a match. */
    static String tag(int fixtureId) { return "match-" + fixtureId; }

    private static String names(MatchSnapshot m, Integer home, Integer away) {
        String left = PushClubNames.shortName(m.homeName());
        String right = PushClubNames.shortName(m.awayName());
        if (home == null || away == null) return left + DASH + right;
        return left + " " + home + DASH + away + " " + right;
    }

    // ---- storage ----

    /** Stores a match event and fans it out with one INSERT ... SELECT. Returns the recipient count. */
    int create(EventDraft draft, MatchSnapshot m, Instant now) {
        long eventId = repository.insertEvent(draft, now);
        boolean night = settings.isNight(LocalTime.ofInstant(now, PushSettings.VIETNAM));
        int recipients = repository.insertMatchDeliveries(eventId, m.fixtureId(), m.homeClubId(), m.awayClubId(),
                preference(draft.type()), night, now);
        repository.setRecipients(eventId, recipients);
        Long delayMs = draft.dataFetchedAt() == null ? null : Duration.between(draft.dataFetchedAt(), now).toMillis();
        log.info("PUSH_EVENT type={} fixture={} score={} minute={} delayMs={} recipients={} night={} dryRun={}",
                draft.type(), draft.fixtureId(), draft.home() == null ? "-" : draft.home() + "-" + draft.away(),
                draft.minute() == null ? "-" : draft.minute(), delayMs == null ? "-" : delayMs, recipients, night,
                settings.dryRun());
        return recipients;
    }

    /** POST /api/push/test: one delivery to one device, independent of matches and the night window. */
    void createTest(long deviceId, Instant now) {
        EventDraft draft = new EventDraft(null, "TEST", null, null, null, "PrismaXI",
                "Thông báo thử: thiết bị này đã nhận được thông báo.", "/", "prismaxi-test", "normal",
                "TEST:" + deviceId + ":" + UUID.randomUUID(), null, now.plus(TEST_DEADLINE));
        long eventId = repository.insertEvent(draft, now);
        repository.setRecipients(eventId, repository.insertDeviceDelivery(eventId, deviceId, now));
        log.info("PUSH_EVENT type=TEST recipients=1 dryRun={}", settings.dryRun());
    }

    private static String preference(String type) {
        return switch (type) {
            case "KICKOFF" -> "kickoff_enabled";
            case "GOAL", "GOAL_CANCELLED" -> "goals_enabled";
            case "FULL_TIME" -> "full_time_enabled";
            default -> throw new IllegalArgumentException("No preference for " + type);
        };
    }
}
