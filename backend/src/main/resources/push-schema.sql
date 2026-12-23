-- Web Push "Theo dõi đội và thông báo đẩy" (2026/27) schema for local/H2.
-- Production uses backend/sql/2026-12-23-push-mysql.sql, then backend/sql/2026-12-24-push-inbox-mysql.sql.
-- All timestamps are UTC. The ALTER statements at the end upgrade a local H2 file created before 24/12/2026.
-- cookie_hash is HMAC-SHA-256(server secret, device cookie) in hex; the raw cookie is never stored.
-- endpoint_hash is SHA-256(endpoint) in hex, so one push subscription maps to at most one device.

CREATE TABLE IF NOT EXISTS push_devices (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    cookie_hash CHAR(64) NOT NULL,
    endpoint VARCHAR(1024),
    endpoint_hash CHAR(64),
    p256dh VARCHAR(100),
    auth_secret VARCHAR(40),
    kickoff_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    goals_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    full_time_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    night_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    red_cards_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    -- Inbox read mark: everything up to this event (created_at, then id) is read. Only ever moves forward.
    inbox_seen_at TIMESTAMP(6),
    inbox_seen_event_id BIGINT,
    -- ACTIVE: has a subscription. NO_SUBSCRIPTION: follows only. GONE: push service answered 404/410.
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    last_used_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT uk_push_devices_cookie UNIQUE (cookie_hash),
    CONSTRAINT uk_push_devices_endpoint UNIQUE (endpoint_hash),
    CONSTRAINT ck_push_devices_status CHECK (status IN ('ACTIVE', 'NO_SUBSCRIPTION', 'GONE')),
    CONSTRAINT ck_push_devices_subscription CHECK (status <> 'ACTIVE'
        OR (endpoint IS NOT NULL AND endpoint_hash IS NOT NULL AND p256dh IS NOT NULL AND auth_secret IS NOT NULL))
);

CREATE TABLE IF NOT EXISTS push_club_follows (
    device_id BIGINT NOT NULL,
    club_id INTEGER NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (device_id, club_id),
    CONSTRAINT fk_push_club_follows_device FOREIGN KEY (device_id) REFERENCES push_devices(id),
    CONSTRAINT fk_push_club_follows_club FOREIGN KEY (club_id) REFERENCES clubs(id)
);

CREATE INDEX IF NOT EXISTS push_club_follows_club_idx ON push_club_follows (club_id, device_id);

CREATE TABLE IF NOT EXISTS push_match_bells (
    device_id BIGINT NOT NULL,
    fixture_id INTEGER NOT NULL,
    enabled BOOLEAN NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (device_id, fixture_id),
    CONSTRAINT fk_push_match_bells_device FOREIGN KEY (device_id) REFERENCES push_devices(id),
    CONSTRAINT fk_push_match_bells_fixture FOREIGN KEY (fixture_id) REFERENCES fixtures(id)
);

CREATE INDEX IF NOT EXISTS push_match_bells_fixture_idx ON push_match_bells (fixture_id, device_id);

-- Last processed state per match. Every change is a conditional UPDATE on seq (optimistic lock) in the
-- same transaction that inserts the events, so restarts and parallel instances never duplicate events.
CREATE TABLE IF NOT EXISTS push_match_states (
    fixture_id INTEGER NOT NULL PRIMARY KEY,
    status VARCHAR(8) NOT NULL,
    home_score INTEGER,
    away_score INTEGER,
    -- A lower score is applied only when two different FPL fetches agree; the first one is parked here with
    -- the time it was fetched (LiveScoreService.FetchedMatch), so a later tick re-reading it cannot confirm it.
    pending_home INTEGER,
    pending_away INTEGER,
    pending_fetched_at TIMESTAMP(6),
    seq BIGINT NOT NULL,
    kickoff_notified_for TIMESTAMP(6),
    full_time_at TIMESTAMP(6),
    full_time_done BOOLEAN NOT NULL DEFAULT FALSE,
    -- Goals already handled (player, side, own goal, occurrence, name), one per line; NULL = no baseline yet.
    goals_seen VARCHAR(2000),
    -- A score increase waiting for scorer names: until a newer FPL fetch, at most 60 seconds.
    goal_wait_home INTEGER,
    goal_wait_away INTEGER,
    goal_wait_since TIMESTAMP(6),
    goal_wait_fetched_at TIMESTAMP(6),
    -- Players already shown a red card (never shrinks); NULL = no baseline yet.
    red_cards_seen VARCHAR(1000),
    updated_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT fk_push_match_states_fixture FOREIGN KEY (fixture_id) REFERENCES fixtures(id),
    CONSTRAINT ck_push_match_states_status CHECK (status IN ('PRE', 'LIVE', 'FT'))
);

CREATE TABLE IF NOT EXISTS push_events (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    fixture_id INTEGER,
    type VARCHAR(16) NOT NULL,
    home_score INTEGER,
    away_score INTEGER,
    match_minute INTEGER,
    title VARCHAR(200) NOT NULL,
    body VARCHAR(200) NOT NULL,
    url VARCHAR(300) NOT NULL,
    tag VARCHAR(64) NOT NULL,
    urgency VARCHAR(10) NOT NULL,
    dedupe_key VARCHAR(100) NOT NULL,
    data_fetched_at TIMESTAMP(6),
    created_at TIMESTAMP(6) NOT NULL,
    deadline_at TIMESTAMP(6) NOT NULL,
    recipients INTEGER NOT NULL DEFAULT 0,
    -- GOAL only: the goals this event announced, so a later change of scorer can fix the stored title.
    scorers VARCHAR(1000),
    dry_run BOOLEAN,
    CONSTRAINT uk_push_events_dedupe UNIQUE (dedupe_key),
    CONSTRAINT fk_push_events_fixture FOREIGN KEY (fixture_id) REFERENCES fixtures(id),
    CONSTRAINT ck_push_events_type CHECK (type IN ('KICKOFF', 'GOAL', 'GOAL_CANCELLED', 'RED_CARD', 'FULL_TIME', 'TEST'))
);

CREATE INDEX IF NOT EXISTS push_events_created_idx ON push_events (created_at);

CREATE TABLE IF NOT EXISTS push_deliveries (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    -- PENDING -> SENDING (leased) -> SENT | GONE | FAILED | EXPIRED | DRY_RUN
    status VARCHAR(16) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMP(6) NOT NULL,
    lease_owner CHAR(32),
    lease_until TIMESTAMP(6),
    last_status_code INTEGER,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT uk_push_deliveries_event_device UNIQUE (event_id, device_id),
    CONSTRAINT fk_push_deliveries_event FOREIGN KEY (event_id) REFERENCES push_events(id),
    CONSTRAINT fk_push_deliveries_device FOREIGN KEY (device_id) REFERENCES push_devices(id),
    CONSTRAINT ck_push_deliveries_status CHECK (status IN ('PENDING', 'SENDING', 'SENT', 'GONE', 'FAILED', 'EXPIRED', 'DRY_RUN'))
);

CREATE INDEX IF NOT EXISTS push_deliveries_due_idx ON push_deliveries (status, next_attempt_at);
CREATE INDEX IF NOT EXISTS push_deliveries_lease_idx ON push_deliveries (lease_owner);
CREATE INDEX IF NOT EXISTS push_deliveries_device_idx ON push_deliveries (device_id);

-- Upgrade of a local H2 file that already has the 23/12/2026 tables (no-ops on a new file).
ALTER TABLE push_devices ADD COLUMN IF NOT EXISTS red_cards_enabled BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE push_devices ADD COLUMN IF NOT EXISTS inbox_seen_at TIMESTAMP(6);
ALTER TABLE push_devices ADD COLUMN IF NOT EXISTS inbox_seen_event_id BIGINT;
ALTER TABLE push_match_states ADD COLUMN IF NOT EXISTS goals_seen VARCHAR(2000);
ALTER TABLE push_match_states ADD COLUMN IF NOT EXISTS goal_wait_home INTEGER;
ALTER TABLE push_match_states ADD COLUMN IF NOT EXISTS goal_wait_away INTEGER;
ALTER TABLE push_match_states ADD COLUMN IF NOT EXISTS goal_wait_since TIMESTAMP(6);
ALTER TABLE push_match_states ADD COLUMN IF NOT EXISTS goal_wait_fetched_at TIMESTAMP(6);
ALTER TABLE push_match_states ADD COLUMN IF NOT EXISTS red_cards_seen VARCHAR(1000);
ALTER TABLE push_events ADD COLUMN IF NOT EXISTS scorers VARCHAR(1000);
ALTER TABLE push_events ADD COLUMN IF NOT EXISTS dry_run BOOLEAN;
ALTER TABLE push_events DROP CONSTRAINT IF EXISTS ck_push_events_type;
ALTER TABLE push_events ADD CONSTRAINT ck_push_events_type
    CHECK (type IN ('KICKOFF', 'GOAL', 'GOAL_CANCELLED', 'RED_CARD', 'FULL_TIME', 'TEST'));
