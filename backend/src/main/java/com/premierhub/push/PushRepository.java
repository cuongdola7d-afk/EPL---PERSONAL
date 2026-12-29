package com.premierhub.push;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** JDBC access to the push_* tables. All instants are stored as UTC timestamps. */
@Repository
class PushRepository {
    static final int LEAGUE_ID = 39;
    static final int SEASON_YEAR = 2026;

    record Device(long id, String endpoint, String endpointHash, String p256dh, String authSecret,
                  boolean kickoff, boolean goals, boolean fullTime, boolean night, boolean redCards, String status) {
        boolean active() { return "ACTIVE".equals(status); }
    }

    record Subscription(String endpoint, String endpointHash, String p256dh, String authSecret) { }

    record Bell(int fixtureId, boolean enabled) { }

    /**
     * Processed state of one match. {@code goalsSeen}/{@code redCardsSeen} are PushGoals encodings (null: no
     * baseline yet); {@code goalWait*} is a score increase waiting for scorer names.
     */
    record MatchState(int fixtureId, String status, Integer home, Integer away, Integer pendingHome,
                      Integer pendingAway, Instant pendingFetchedAt, long seq, Instant kickoffNotifiedFor,
                      Instant fullTimeAt, boolean fullTimeDone, String goalsSeen, Integer goalWaitHome,
                      Integer goalWaitAway, Instant goalWaitSince, Instant goalWaitFetchedAt, String redCardsSeen) {
        /** A state with nothing about scorers or red cards yet. */
        MatchState(int fixtureId, String status, Integer home, Integer away, Integer pendingHome, Integer pendingAway,
                   Instant pendingFetchedAt, long seq, Instant kickoffNotifiedFor, Instant fullTimeAt, boolean fullTimeDone) {
            this(fixtureId, status, home, away, pendingHome, pendingAway, pendingFetchedAt, seq, kickoffNotifiedFor,
                    fullTimeAt, fullTimeDone, null, null, null, null, null, null);
        }
    }

    /** {@code scorers}: GOAL only, the goals it announced; {@code who}: scorer or player names for the log line. */
    record EventDraft(Integer fixtureId, String type, Integer home, Integer away, Integer minute,
                      String title, String body, String url, String tag, String urgency, String dedupeKey,
                      Instant dataFetchedAt, Instant deadline, String scorers, String who) { }

    /** A GOAL event that can still be renamed (its scorers are known to the detector). */
    record GoalEventRow(long id, String scorers) { }

    record Club(int id, String name) { }

    /** A bell on a match that is not over yet, with both clubs. */
    record OpenBell(int fixtureId, boolean enabled, Club home, Club away) { }

    /** One notification of this device's inbox. {@code read}: at or before the device's read mark. */
    record InboxItem(long id, int fixtureId, Club home, Club away, String type, String title, String body, String url,
                     Instant createdAt, boolean read) { }

    /** A claimed delivery with everything needed to send it outside any transaction. */
    record Claimed(long deliveryId, int attempts, long eventId, String type, String title, String body, String url,
                   String tag, String urgency, Integer fixtureId, Instant deadline, long deviceId, String deviceStatus,
                   String endpoint, String endpointHash, String p256dh, String authSecret) { }

    /** Outcome of one send attempt, written back in one batch. */
    record Outcome(long deliveryId, String status, int attempts, Instant nextAttemptAt, Integer statusCode,
                   Long goneDeviceId, String goneEndpointHash) { }

    private static final String DEVICE_COLUMNS = "id, endpoint, endpoint_hash, p256dh, auth_secret, kickoff_enabled, "
            + "goals_enabled, full_time_enabled, night_enabled, red_cards_enabled, status";
    private static final RowMapper<Device> DEVICE = (rs, row) -> new Device(rs.getLong("id"), rs.getString("endpoint"),
            rs.getString("endpoint_hash"), rs.getString("p256dh"), rs.getString("auth_secret"),
            rs.getBoolean("kickoff_enabled"), rs.getBoolean("goals_enabled"), rs.getBoolean("full_time_enabled"),
            rs.getBoolean("night_enabled"), rs.getBoolean("red_cards_enabled"), rs.getString("status"));

    private final JdbcTemplate jdbc;

    PushRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    // ---- devices ----

    Optional<Device> deviceByCookie(String cookieHash, boolean forUpdate) {
        return jdbc.query("SELECT " + DEVICE_COLUMNS + " FROM push_devices WHERE cookie_hash = ?"
                + (forUpdate ? " FOR UPDATE" : ""), DEVICE, cookieHash).stream().findFirst();
    }

    Optional<Device> deviceByEndpoint(String endpointHash, boolean forUpdate) {
        return jdbc.query("SELECT " + DEVICE_COLUMNS + " FROM push_devices WHERE endpoint_hash = ?"
                + (forUpdate ? " FOR UPDATE" : ""), DEVICE, endpointHash).stream().findFirst();
    }

    long insertDevice(String cookieHash, Subscription subscription, Instant now) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("INSERT INTO push_devices (cookie_hash, endpoint, "
                    + "endpoint_hash, p256dh, auth_secret, status, created_at, last_used_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, cookieHash);
            statement.setString(2, subscription == null ? null : subscription.endpoint());
            statement.setString(3, subscription == null ? null : subscription.endpointHash());
            statement.setString(4, subscription == null ? null : subscription.p256dh());
            statement.setString(5, subscription == null ? null : subscription.authSecret());
            statement.setString(6, subscription == null ? "NO_SUBSCRIPTION" : "ACTIVE");
            statement.setTimestamp(7, ts(now));
            statement.setTimestamp(8, ts(now));
            return statement;
        }, keys);
        return java.util.Objects.requireNonNull(keys.getKey(), "generated id").longValue();
    }

    void setSubscription(long deviceId, String cookieHash, Subscription subscription, Instant now) {
        jdbc.update("UPDATE push_devices SET cookie_hash = ?, endpoint = ?, endpoint_hash = ?, p256dh = ?, auth_secret = ?, "
                + "status = 'ACTIVE', last_used_at = ? WHERE id = ?", cookieHash, subscription.endpoint(),
                subscription.endpointHash(), subscription.p256dh(), subscription.authSecret(), ts(now), deviceId);
    }

    void clearSubscription(long deviceId, Instant now) {
        jdbc.update("UPDATE push_devices SET endpoint = NULL, endpoint_hash = NULL, p256dh = NULL, auth_secret = NULL, "
                + "status = 'NO_SUBSCRIPTION', last_used_at = ? WHERE id = ?", ts(now), deviceId);
    }

    void touch(long deviceId, Instant now) {
        jdbc.update("UPDATE push_devices SET last_used_at = ? WHERE id = ?", ts(now), deviceId);
    }

    void lockDevice(long deviceId) {
        jdbc.queryForList("SELECT id FROM push_devices WHERE id = ? FOR UPDATE", Long.class, deviceId);
    }

    /** Moves follows and bells of {@code from} that {@code to} lacks, then deletes {@code from}. */
    void mergeAndDelete(long from, long to) {
        jdbc.update("INSERT INTO push_club_follows (device_id, club_id, created_at) SELECT ?, f.club_id, f.created_at "
                + "FROM push_club_follows f WHERE f.device_id = ? AND NOT EXISTS (SELECT 1 FROM push_club_follows g "
                + "WHERE g.device_id = ? AND g.club_id = f.club_id)", to, from, to);
        jdbc.update("INSERT INTO push_match_bells (device_id, fixture_id, enabled, updated_at) SELECT ?, b.fixture_id, "
                + "b.enabled, b.updated_at FROM push_match_bells b WHERE b.device_id = ? AND NOT EXISTS (SELECT 1 "
                + "FROM push_match_bells c WHERE c.device_id = ? AND c.fixture_id = b.fixture_id)", to, from, to);
        jdbc.update("DELETE FROM push_deliveries WHERE device_id = ?", from);
        jdbc.update("DELETE FROM push_club_follows WHERE device_id = ?", from);
        jdbc.update("DELETE FROM push_match_bells WHERE device_id = ?", from);
        jdbc.update("DELETE FROM push_devices WHERE id = ?", from);
    }

    void updatePreferences(long deviceId, boolean kickoff, boolean goals, boolean fullTime, boolean night, Instant now) {
        jdbc.update("UPDATE push_devices SET kickoff_enabled = ?, goals_enabled = ?, full_time_enabled = ?, "
                + "night_enabled = ?, last_used_at = ? WHERE id = ?", kickoff, goals, fullTime, night, ts(now), deviceId);
    }

    void updateRedCards(long deviceId, boolean redCards) {
        jdbc.update("UPDATE push_devices SET red_cards_enabled = ? WHERE id = ?", redCards, deviceId);
    }

    // ---- follows and bells ----

    List<Integer> follows(long deviceId) {
        return jdbc.queryForList("SELECT club_id FROM push_club_follows WHERE device_id = ? ORDER BY club_id",
                Integer.class, deviceId);
    }

    List<Bell> bells(long deviceId) {
        return jdbc.query("SELECT fixture_id, enabled FROM push_match_bells WHERE device_id = ? ORDER BY fixture_id",
                (rs, row) -> new Bell(rs.getInt(1), rs.getBoolean(2)), deviceId);
    }

    /** Bells on matches not over yet (FINISHED, AWARDED and CANCELLED are left out), with both clubs. */
    List<OpenBell> openBells(long deviceId) {
        return jdbc.query("SELECT b.fixture_id, b.enabled, f.home_club_id, hc.name, f.away_club_id, ac.name "
                + "FROM push_match_bells b JOIN fixtures f ON f.id = b.fixture_id "
                + "JOIN clubs hc ON hc.id = f.home_club_id JOIN clubs ac ON ac.id = f.away_club_id "
                + "WHERE b.device_id = ? AND f.status NOT IN ('FINISHED', 'AWARDED', 'CANCELLED') ORDER BY b.fixture_id",
                (rs, row) -> new OpenBell(rs.getInt(1), rs.getBoolean(2), new Club(rs.getInt(3), rs.getString(4)),
                        new Club(rs.getInt(5), rs.getString(6))), deviceId);
    }

    boolean follows(long deviceId, int clubId) {
        return count("SELECT COUNT(*) FROM push_club_follows WHERE device_id = ? AND club_id = ?", deviceId, clubId) > 0;
    }

    int followCount(long deviceId) {
        return count("SELECT COUNT(*) FROM push_club_follows WHERE device_id = ?", deviceId);
    }

    void insertFollow(long deviceId, int clubId, Instant now) {
        jdbc.update("INSERT INTO push_club_follows (device_id, club_id, created_at) VALUES (?, ?, ?)", deviceId, clubId, ts(now));
    }

    void deleteFollow(long deviceId, int clubId) {
        jdbc.update("DELETE FROM push_club_follows WHERE device_id = ? AND club_id = ?", deviceId, clubId);
    }

    boolean hasBell(long deviceId, int fixtureId) {
        return count("SELECT COUNT(*) FROM push_match_bells WHERE device_id = ? AND fixture_id = ?", deviceId, fixtureId) > 0;
    }

    /** Bells on matches that are not finished yet; old matches do not use up the limit. */
    int openBellCount(long deviceId) {
        return count("SELECT COUNT(*) FROM push_match_bells b JOIN fixtures f ON f.id = b.fixture_id "
                + "WHERE b.device_id = ? AND f.status NOT IN ('FINISHED', 'AWARDED', 'CANCELLED')", deviceId);
    }

    void insertBell(long deviceId, int fixtureId, boolean enabled, Instant now) {
        jdbc.update("INSERT INTO push_match_bells (device_id, fixture_id, enabled, updated_at) VALUES (?, ?, ?, ?)",
                deviceId, fixtureId, enabled, ts(now));
    }

    void updateBell(long deviceId, int fixtureId, boolean enabled, Instant now) {
        jdbc.update("UPDATE push_match_bells SET enabled = ?, updated_at = ? WHERE device_id = ? AND fixture_id = ?",
                enabled, ts(now), deviceId, fixtureId);
    }

    void deleteBell(long deviceId, int fixtureId) {
        jdbc.update("DELETE FROM push_match_bells WHERE device_id = ? AND fixture_id = ?", deviceId, fixtureId);
    }

    boolean clubInSeason(int clubId) {
        return count("SELECT COUNT(*) FROM fixtures WHERE league_id = ? AND season_year = ? "
                + "AND (home_club_id = ? OR away_club_id = ?)", LEAGUE_ID, SEASON_YEAR, clubId, clubId) > 0;
    }

    boolean fixtureInSeason(int fixtureId) {
        return count("SELECT COUNT(*) FROM fixtures WHERE id = ? AND league_id = ? AND season_year = ?",
                fixtureId, LEAGUE_ID, SEASON_YEAR) > 0;
    }

    // ---- match states ----

    private static final String STATE_COLUMNS = "fixture_id, status, home_score, away_score, pending_home, pending_away, "
            + "pending_fetched_at, seq, kickoff_notified_for, full_time_at, full_time_done, goals_seen, goal_wait_home, "
            + "goal_wait_away, goal_wait_since, goal_wait_fetched_at, red_cards_seen";

    private static final RowMapper<MatchState> STATE_ROW = (rs, row) -> new MatchState(rs.getInt(1), rs.getString(2),
            integer(rs, 3), integer(rs, 4), integer(rs, 5), integer(rs, 6), instant(rs, 7), rs.getLong(8), instant(rs, 9),
            instant(rs, 10), rs.getBoolean(11), rs.getString(12), integer(rs, 13), integer(rs, 14), instant(rs, 15),
            instant(rs, 16), rs.getString(17));

    /** Plain read of many states in one statement (no lock), used to skip matches where nothing changed. */
    Map<Integer, MatchState> states(Collection<Integer> fixtureIds) {
        if (fixtureIds.isEmpty()) return Map.of();
        String marks = String.join(",", Collections.nCopies(fixtureIds.size(), "?"));
        Map<Integer, MatchState> result = new HashMap<>();
        for (MatchState state : jdbc.query("SELECT " + STATE_COLUMNS + " FROM push_match_states WHERE fixture_id IN ("
                + marks + ")", STATE_ROW, fixtureIds.toArray())) {
            result.put(state.fixtureId(), state);
        }
        return result;
    }

    Optional<MatchState> lockState(int fixtureId) {
        return jdbc.query("SELECT " + STATE_COLUMNS + " FROM push_match_states WHERE fixture_id = ? FOR UPDATE",
                STATE_ROW, fixtureId).stream().findFirst();
    }

    void insertState(MatchState state, Instant now) {
        jdbc.update("INSERT INTO push_match_states (" + STATE_COLUMNS + ", updated_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                state.fixtureId(), state.status(), state.home(), state.away(), state.pendingHome(), state.pendingAway(),
                ts(state.pendingFetchedAt()), state.seq(), ts(state.kickoffNotifiedFor()), ts(state.fullTimeAt()),
                state.fullTimeDone(), state.goalsSeen(), state.goalWaitHome(), state.goalWaitAway(),
                ts(state.goalWaitSince()), ts(state.goalWaitFetchedAt()), state.redCardsSeen(), ts(now));
    }

    /** Conditional update on the previous sequence number; false when another writer got there first. */
    boolean updateState(MatchState next, long expectedSeq, Instant now) {
        return jdbc.update("UPDATE push_match_states SET status = ?, home_score = ?, away_score = ?, pending_home = ?, "
                + "pending_away = ?, pending_fetched_at = ?, seq = ?, kickoff_notified_for = ?, full_time_at = ?, "
                + "full_time_done = ?, goals_seen = ?, goal_wait_home = ?, goal_wait_away = ?, goal_wait_since = ?, "
                + "goal_wait_fetched_at = ?, red_cards_seen = ?, updated_at = ? WHERE fixture_id = ? AND seq = ?",
                next.status(), next.home(), next.away(), next.pendingHome(), next.pendingAway(), ts(next.pendingFetchedAt()),
                next.seq(), ts(next.kickoffNotifiedFor()), ts(next.fullTimeAt()), next.fullTimeDone(), next.goalsSeen(),
                next.goalWaitHome(), next.goalWaitAway(), ts(next.goalWaitSince()), ts(next.goalWaitFetchedAt()),
                next.redCardsSeen(), ts(now), next.fixtureId(), expectedSeq) == 1;
    }

    // ---- events and deliveries ----

    /** {@code dryRun}: created while push only logs; such events never show in an inbox. */
    long insertEvent(EventDraft draft, Instant now, boolean dryRun) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("INSERT INTO push_events (fixture_id, type, home_score, "
                    + "away_score, match_minute, title, body, url, tag, urgency, dedupe_key, data_fetched_at, created_at, deadline_at, "
                    + "scorers, dry_run) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS);
            statement.setObject(1, draft.fixtureId());
            statement.setString(2, draft.type());
            statement.setObject(3, draft.home());
            statement.setObject(4, draft.away());
            statement.setObject(5, draft.minute());
            statement.setString(6, draft.title());
            statement.setString(7, draft.body());
            statement.setString(8, draft.url());
            statement.setString(9, draft.tag());
            statement.setString(10, draft.urgency());
            statement.setString(11, draft.dedupeKey());
            statement.setTimestamp(12, ts(draft.dataFetchedAt()));
            statement.setTimestamp(13, ts(now));
            statement.setTimestamp(14, ts(draft.deadline()));
            statement.setString(15, draft.scorers());
            statement.setBoolean(16, dryRun);
            return statement;
        }, keys);
        return java.util.Objects.requireNonNull(keys.getKey(), "generated id").longValue();
    }

    /**
     * Creates every delivery of a match event in one INSERT ... SELECT. A device receives at most one row:
     * bell enabled = yes; bell disabled = no; no bell = yes when it follows either club.
     */
    int insertMatchDeliveries(long eventId, int fixtureId, int homeClubId, int awayClubId, String preferenceColumn,
                              boolean nightOnly, Instant now) {
        if (!List.of("kickoff_enabled", "goals_enabled", "red_cards_enabled", "full_time_enabled").contains(preferenceColumn)) {
            throw new IllegalArgumentException("Unknown preference column.");
        }
        String sql = "INSERT INTO push_deliveries (event_id, device_id, status, attempts, next_attempt_at, created_at, updated_at) "
                + "SELECT ?, d.id, 'PENDING', 0, ?, ?, ? FROM push_devices d "
                + "WHERE d.status = 'ACTIVE' AND d." + preferenceColumn + " = TRUE"
                + (nightOnly ? " AND d.night_enabled = TRUE" : "")
                + " AND (EXISTS (SELECT 1 FROM push_match_bells b WHERE b.device_id = d.id AND b.fixture_id = ? AND b.enabled = TRUE)"
                + " OR (NOT EXISTS (SELECT 1 FROM push_match_bells b WHERE b.device_id = d.id AND b.fixture_id = ?)"
                + " AND EXISTS (SELECT 1 FROM push_club_follows f WHERE f.device_id = d.id AND f.club_id IN (?, ?))))";
        return jdbc.update(sql, eventId, ts(now), ts(now), ts(now), fixtureId, fixtureId, homeClubId, awayClubId);
    }

    int insertDeviceDelivery(long eventId, long deviceId, Instant now) {
        return jdbc.update("INSERT INTO push_deliveries (event_id, device_id, status, attempts, next_attempt_at, created_at, "
                + "updated_at) VALUES (?, ?, 'PENDING', 0, ?, ?, ?)", eventId, deviceId, ts(now), ts(now), ts(now));
    }

    void setRecipients(long eventId, int recipients) {
        jdbc.update("UPDATE push_events SET recipients = ? WHERE id = ?", recipients, eventId);
    }

    // ---- scorer names after sending ----

    List<GoalEventRow> renamableGoals(int fixtureId) {
        return jdbc.query("SELECT id, scorers FROM push_events WHERE fixture_id = ? AND type = 'GOAL' AND scorers IS NOT NULL "
                + "ORDER BY created_at, id", (rs, row) -> new GoalEventRow(rs.getLong(1), rs.getString(2)), fixtureId);
    }

    /** Fixes the stored text of an event already sent; nothing is sent again. */
    void renameGoal(long eventId, String title, String scorers) {
        jdbc.update("UPDATE push_events SET title = ?, scorers = ? WHERE id = ?", title, scorers, eventId);
    }

    /** After a cancelled goal the earlier GOAL events keep their titles: which one was cancelled is unknown. */
    void freezeGoals(int fixtureId) {
        jdbc.update("UPDATE push_events SET scorers = NULL WHERE fixture_id = ? AND type = 'GOAL' AND scorers IS NOT NULL",
                fixtureId);
    }

    // ---- inbox ----

    /** The inbox rows of one device since a time: no TEST, nothing of a dry run. */
    private static final String INBOX_FROM = " FROM push_deliveries d JOIN push_events e ON e.id = d.event_id "
            + "JOIN fixtures f ON f.id = e.fixture_id JOIN clubs hc ON hc.id = f.home_club_id "
            + "JOIN clubs ac ON ac.id = f.away_club_id "
            + "WHERE d.device_id = ? AND e.type <> 'TEST' AND d.status <> 'DRY_RUN' "
            // dry_run NULL: made by the code before 2026-12-24, which production only ever ran as a dry run.
            + "AND e.dry_run = FALSE "
            + "AND e.created_at >= ?";

    /**
     * Newest notifications of a device (any delivery status but DRY_RUN, TEST left out): also EXPIRED and FAILED,
     * which never reached the lock screen. "Newer" is created_at, then id, like the sender's superseded check.
     */
    List<InboxItem> inbox(long deviceId, Instant since, int limit) {
        // rs.getTimestamp, not queryForMap: MySQL Connector/J gives DATETIME as LocalDateTime there, H2 as Timestamp.
        Object[] mark = jdbc.queryForObject("SELECT inbox_seen_at, inbox_seen_event_id FROM push_devices WHERE id = ?",
                (rs, row) -> new Object[] {instant(rs, 1), rs.getObject(2) == null ? null : rs.getLong(2)}, deviceId);
        Instant seenAt = (Instant) mark[0];
        Long seenId = (Long) mark[1];
        return jdbc.query("SELECT e.id, e.fixture_id, f.home_club_id, hc.name, f.away_club_id, ac.name, e.type, e.title, "
                + "e.body, e.url, e.created_at" + INBOX_FROM + " ORDER BY e.created_at DESC, e.id DESC LIMIT ?", (rs, row) -> {
                    Instant created = instant(rs, 11);
                    long id = rs.getLong(1);
                    boolean read = seenAt != null && (created.isBefore(seenAt)
                            || (created.equals(seenAt) && seenId != null && id <= seenId));
                    return new InboxItem(id, rs.getInt(2), new Club(rs.getInt(3), rs.getString(4)),
                            new Club(rs.getInt(5), rs.getString(6)), rs.getString(7), rs.getString(8), rs.getString(9),
                            rs.getString(10), created, read);
                }, deviceId, ts(since), limit);
    }

    /** The inbox event's time, when it is one of this device's own notifications. */
    Optional<Instant> inboxEventTime(long deviceId, long eventId, Instant since) {
        return jdbc.query("SELECT e.created_at" + INBOX_FROM + " AND e.id = ?", (rs, row) -> instant(rs, 1),
                deviceId, ts(since), eventId).stream().findFirst();
    }

    /** Moves the read mark forward to (createdAt, eventId); never backward. */
    void markSeen(long deviceId, Instant createdAt, long eventId) {
        jdbc.update("UPDATE push_devices SET inbox_seen_at = ?, inbox_seen_event_id = ? WHERE id = ? AND ("
                + "inbox_seen_at IS NULL OR inbox_seen_at < ? OR (inbox_seen_at = ? AND inbox_seen_event_id < ?))",
                ts(createdAt), eventId, deviceId, ts(createdAt), ts(createdAt), eventId);
    }

    /**
     * Leases up to {@code limit} due deliveries for {@code owner}. Each statement commits on its own:
     * the conditional UPDATE is what makes a row belong to one claimer (no SKIP LOCKED needed).
     * A crashed claimer's rows become due again when the lease (stored in next_attempt_at) runs out.
     */
    /**
     * Among the given (claimed) deliveries, those whose device already has a delivery of a newer event of the
     * same match, in any status: sending them would put an older score in the match's single notification slot.
     * TEST events have no match and are never superseded. One statement for the whole batch. "Newer" is
     * created_at, then id: auto-increment ids are not guaranteed to grow across TiDB servers.
     */
    Set<Long> superseded(Collection<Long> deliveryIds) {
        if (deliveryIds.isEmpty()) return Set.of();
        String marks = String.join(",", Collections.nCopies(deliveryIds.size(), "?"));
        return new HashSet<>(jdbc.queryForList("SELECT d.id FROM push_deliveries d JOIN push_events e ON e.id = d.event_id "
                + "WHERE d.id IN (" + marks + ") AND e.fixture_id IS NOT NULL AND e.type <> 'TEST' AND EXISTS ("
                + "SELECT 1 FROM push_deliveries n JOIN push_events ne ON ne.id = n.event_id "
                + "WHERE n.device_id = d.device_id AND ne.fixture_id = e.fixture_id AND ne.type <> 'TEST' "
                + "AND (ne.created_at > e.created_at OR (ne.created_at = e.created_at AND ne.id > e.id)))",
                Long.class, deliveryIds.toArray()));
    }

    List<Claimed> claim(String owner, Instant now, Instant leaseUntil, int limit) {
        List<Long> ids = jdbc.queryForList("SELECT id FROM push_deliveries WHERE status IN ('PENDING', 'SENDING') "
                + "AND next_attempt_at <= ? ORDER BY next_attempt_at, id LIMIT ?", Long.class, ts(now), limit);
        if (ids.isEmpty()) return List.of();
        String in = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        int claimed = jdbc.update("UPDATE push_deliveries SET status = 'SENDING', attempts = attempts + 1, lease_owner = ?, "
                + "lease_until = ?, next_attempt_at = ?, updated_at = ? WHERE id IN (" + in + ") "
                + "AND status IN ('PENDING', 'SENDING') AND next_attempt_at <= ?",
                owner, ts(leaseUntil), ts(leaseUntil), ts(now), ts(now));
        if (claimed == 0) return List.of();
        return jdbc.query("SELECT d.id, d.attempts, e.id, e.type, e.title, e.body, e.url, e.tag, e.urgency, e.fixture_id, "
                + "e.deadline_at, v.id, v.status, v.endpoint, v.endpoint_hash, v.p256dh, v.auth_secret "
                + "FROM push_deliveries d JOIN push_events e ON e.id = d.event_id JOIN push_devices v ON v.id = d.device_id "
                + "WHERE d.lease_owner = ? AND d.status = 'SENDING' ORDER BY d.id",
                (rs, row) -> new Claimed(rs.getLong(1), rs.getInt(2), rs.getLong(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), integer(rs, 10),
                        instant(rs, 11), rs.getLong(12), rs.getString(13), rs.getString(14), rs.getString(15),
                        rs.getString(16), rs.getString(17)), owner);
    }

    /** When the earliest waiting delivery (retry, or a lease running out) becomes due; empty when none waits. */
    Optional<Instant> nextAttemptAt() {
        List<Instant> next = jdbc.query("SELECT MIN(next_attempt_at) FROM push_deliveries "
                + "WHERE status IN ('PENDING', 'SENDING')", (rs, row) -> instant(rs, 1));
        return next.isEmpty() ? Optional.empty() : Optional.ofNullable(next.getFirst());
    }

    /** Writes outcomes of one claim; rows whose lease was taken over by another claimer are left alone. */
    void record(String owner, List<Outcome> outcomes, Instant now) {
        if (outcomes.isEmpty()) return;
        jdbc.batchUpdate("UPDATE push_deliveries SET status = ?, attempts = ?, next_attempt_at = ?, last_status_code = ?, "
                + "lease_owner = NULL, lease_until = NULL, updated_at = ? WHERE id = ? AND lease_owner = ?",
                outcomes, 200, (statement, outcome) -> {
                    statement.setString(1, outcome.status());
                    statement.setInt(2, outcome.attempts());
                    statement.setTimestamp(3, ts(outcome.nextAttemptAt() == null ? now : outcome.nextAttemptAt()));
                    statement.setObject(4, outcome.statusCode());
                    statement.setTimestamp(5, ts(now));
                    statement.setLong(6, outcome.deliveryId());
                    statement.setString(7, owner);
                });
        List<Outcome> gone = new ArrayList<>();
        for (Outcome outcome : outcomes) if (outcome.goneDeviceId() != null) gone.add(outcome);
        if (!gone.isEmpty()) {
            // Only when the endpoint is still the one that failed: the browser may have resubscribed meanwhile.
            jdbc.batchUpdate("UPDATE push_devices SET endpoint = NULL, endpoint_hash = NULL, p256dh = NULL, auth_secret = NULL, "
                    + "status = 'GONE' WHERE id = ? AND endpoint_hash = ?", gone, 200, (statement, outcome) -> {
                        statement.setLong(1, outcome.goneDeviceId());
                        statement.setString(2, outcome.goneEndpointHash());
                    });
        }
    }

    // ---- retention ----

    int purgeDeliveries(Instant before) {
        return jdbc.update("DELETE FROM push_deliveries WHERE event_id IN (SELECT id FROM push_events WHERE created_at < ?)",
                ts(before));
    }

    int purgeEvents(Instant before) {
        return jdbc.update("DELETE FROM push_events WHERE created_at < ?", ts(before));
    }

    int purgeStates(Instant before) {
        return jdbc.update("DELETE FROM push_match_states WHERE updated_at < ?", ts(before));
    }

    private int count(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    static Timestamp ts(Instant instant) { return instant == null ? null : Timestamp.from(instant); }

    private static Integer integer(ResultSet rs, int column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static Instant instant(ResultSet rs, int column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
