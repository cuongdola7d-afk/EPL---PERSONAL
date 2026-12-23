-- Production MySQL 8.0.17+ / TiDB v8.5.3 migration for Web Push "Theo dõi đội và thông báo đẩy" (2026/27).
-- Additive only: creates the six push_* tables; does not touch existing tables.
-- Requires fixtures.id INTEGER and clubs.id INTEGER.
-- TiDB: CHECK constraints are only enforced with tidb_enable_check_constraint = ON (verify with the preflight).
-- No SERIALIZABLE, no SKIP LOCKED: duplicates are prevented by unique keys and conditional UPDATEs.
-- All DATETIME(6) values are UTC. Safe to re-run (idempotent). Run 2026-12-23-push-preflight.sql first.
SET time_zone = '+00:00';

CREATE TABLE IF NOT EXISTS push_devices (
    id BIGINT NOT NULL AUTO_INCREMENT,
    cookie_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    endpoint VARCHAR(1024) CHARACTER SET ascii COLLATE ascii_bin NULL,
    endpoint_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    p256dh VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NULL,
    auth_secret VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NULL,
    kickoff_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    goals_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    full_time_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    night_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(16) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    last_used_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_push_devices_cookie (cookie_hash),
    UNIQUE KEY uk_push_devices_endpoint (endpoint_hash),
    CONSTRAINT ck_push_devices_status CHECK (status IN ('ACTIVE', 'NO_SUBSCRIPTION', 'GONE')),
    CONSTRAINT ck_push_devices_subscription CHECK (status <> 'ACTIVE'
        OR (endpoint IS NOT NULL AND endpoint_hash IS NOT NULL AND p256dh IS NOT NULL AND auth_secret IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS push_club_follows (
    device_id BIGINT NOT NULL,
    club_id INTEGER NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (device_id, club_id),
    KEY push_club_follows_club_idx (club_id, device_id),
    CONSTRAINT fk_push_club_follows_device FOREIGN KEY (device_id) REFERENCES push_devices(id),
    CONSTRAINT fk_push_club_follows_club FOREIGN KEY (club_id) REFERENCES clubs(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS push_match_bells (
    device_id BIGINT NOT NULL,
    fixture_id INTEGER NOT NULL,
    enabled BOOLEAN NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (device_id, fixture_id),
    KEY push_match_bells_fixture_idx (fixture_id, device_id),
    CONSTRAINT fk_push_match_bells_device FOREIGN KEY (device_id) REFERENCES push_devices(id),
    CONSTRAINT fk_push_match_bells_fixture FOREIGN KEY (fixture_id) REFERENCES fixtures(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS push_match_states (
    fixture_id INTEGER NOT NULL,
    status VARCHAR(8) NOT NULL,
    home_score INTEGER NULL,
    away_score INTEGER NULL,
    pending_home INTEGER NULL,
    pending_away INTEGER NULL,
    pending_fetched_at DATETIME(6) NULL,
    seq BIGINT NOT NULL,
    kickoff_notified_for DATETIME(6) NULL,
    full_time_at DATETIME(6) NULL,
    full_time_done BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (fixture_id),
    CONSTRAINT fk_push_match_states_fixture FOREIGN KEY (fixture_id) REFERENCES fixtures(id),
    CONSTRAINT ck_push_match_states_status CHECK (status IN ('PRE', 'LIVE', 'FT'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS push_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    fixture_id INTEGER NULL,
    type VARCHAR(16) NOT NULL,
    home_score INTEGER NULL,
    away_score INTEGER NULL,
    match_minute INTEGER NULL,
    title VARCHAR(200) NOT NULL,
    body VARCHAR(200) NOT NULL,
    url VARCHAR(300) NOT NULL,
    tag VARCHAR(64) NOT NULL,
    urgency VARCHAR(10) NOT NULL,
    dedupe_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    data_fetched_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    deadline_at DATETIME(6) NOT NULL,
    recipients INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_push_events_dedupe (dedupe_key),
    KEY push_events_created_idx (created_at),
    CONSTRAINT fk_push_events_fixture FOREIGN KEY (fixture_id) REFERENCES fixtures(id),
    CONSTRAINT ck_push_events_type CHECK (type IN ('KICKOFF', 'GOAL', 'GOAL_CANCELLED', 'FULL_TIME', 'TEST'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS push_deliveries (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at DATETIME(6) NOT NULL,
    lease_owner CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
    lease_until DATETIME(6) NULL,
    last_status_code INTEGER NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_push_deliveries_event_device (event_id, device_id),
    KEY push_deliveries_due_idx (status, next_attempt_at),
    KEY push_deliveries_lease_idx (lease_owner),
    KEY push_deliveries_device_idx (device_id),
    CONSTRAINT fk_push_deliveries_event FOREIGN KEY (event_id) REFERENCES push_events(id),
    CONSTRAINT fk_push_deliveries_device FOREIGN KEY (device_id) REFERENCES push_devices(id),
    CONSTRAINT ck_push_deliveries_status CHECK (status IN ('PENDING', 'SENDING', 'SENT', 'GONE', 'FAILED', 'EXPIRED', 'DRY_RUN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- Verification (expected: six tables present, 0 rows each).
SELECT TABLE_NAME, ENGINE, TABLE_COLLATION FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('push_devices', 'push_club_follows', 'push_match_bells',
    'push_match_states', 'push_events', 'push_deliveries')
ORDER BY TABLE_NAME;
SELECT COUNT(*) AS push_devices FROM push_devices;
SELECT COUNT(*) AS push_events FROM push_events;
SELECT COUNT(*) AS push_deliveries FROM push_deliveries;
