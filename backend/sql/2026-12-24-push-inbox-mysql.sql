-- Production TiDB v8.5 (TiDB Cloud Starter, database defaultdb) migration for the push inbox, scorer names and
-- red cards (2026/27). Run after 2026-12-23-push-mysql.sql and 2026-12-24-push-inbox-preflight.sql.
--
-- Additive: adds nullable (or defaulted) columns to three push_* tables and widens the push_events type CHECK to
-- accept RED_CARD. No row is changed or deleted, so the backend already running keeps working before the new code
-- is deployed: it never reads the new columns, its inserts get the defaults (red cards on, no read mark, no names).
--
-- Safe to re-run: ADD COLUMN IF NOT EXISTS (TiDB; plain MySQL 8.0 has no such clause), and the CHECK is dropped
-- and added again (see below). TiDB enforces CHECK only with tidb_enable_check_constraint = ON (see the preflight).
-- All DATETIME(6) values are UTC.
SET time_zone = '+00:00';

-- push_devices: the "Thẻ đỏ" preference and the inbox read mark (created_at, event id of the newest message read).
ALTER TABLE push_devices ADD COLUMN IF NOT EXISTS red_cards_enabled BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE push_devices ADD COLUMN IF NOT EXISTS inbox_seen_at DATETIME(6) NULL;
ALTER TABLE push_devices ADD COLUMN IF NOT EXISTS inbox_seen_event_id BIGINT NULL;

-- push_match_states: the goals and red cards already handled, and the wait for scorer names (at most 60 s).
ALTER TABLE push_match_states ADD COLUMN IF NOT EXISTS goals_seen VARCHAR(2000) NULL;
ALTER TABLE push_match_states ADD COLUMN IF NOT EXISTS goal_wait_home INTEGER NULL;
ALTER TABLE push_match_states ADD COLUMN IF NOT EXISTS goal_wait_away INTEGER NULL;
ALTER TABLE push_match_states ADD COLUMN IF NOT EXISTS goal_wait_since DATETIME(6) NULL;
ALTER TABLE push_match_states ADD COLUMN IF NOT EXISTS goal_wait_fetched_at DATETIME(6) NULL;
ALTER TABLE push_match_states ADD COLUMN IF NOT EXISTS red_cards_seen VARCHAR(1000) NULL;

-- push_events: the scorers of a GOAL message, so its title can be fixed later without sending again; and whether
-- the event was made in a dry run. Inboxes show only dry_run = FALSE, so NULL (every event made before this
-- release, all of them in production's dry run) never shows.
ALTER TABLE push_events ADD COLUMN IF NOT EXISTS scorers VARCHAR(1000) NULL;
ALTER TABLE push_events ADD COLUMN IF NOT EXISTS dry_run BOOLEAN NULL;

-- push_events.type: add RED_CARD. TiDB v8.5 has no DROP CONSTRAINT IF EXISTS and refuses DROP + ADD of a CHECK in
-- one ALTER (error 8200), so these are two statements: for that moment the type is unchecked (the backend only
-- writes listed types). A second run drops the new CHECK and adds it again. If a run stopped between the two
-- (the preflight then lists no ck_push_events_type), run only the ADD CONSTRAINT statement.
ALTER TABLE push_events DROP CONSTRAINT ck_push_events_type;
ALTER TABLE push_events ADD CONSTRAINT ck_push_events_type
    CHECK (type IN ('KICKOFF', 'GOAL', 'GOAL_CANCELLED', 'RED_CARD', 'FULL_TIME', 'TEST'));

-- Verification (expected: the 11 columns below; the CHECK lists RED_CARD; row counts unchanged from the preflight).
SELECT DATABASE() AS db, VERSION() AS version;
SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND (
    (TABLE_NAME = 'push_devices' AND COLUMN_NAME IN ('red_cards_enabled', 'inbox_seen_at', 'inbox_seen_event_id'))
    OR (TABLE_NAME = 'push_match_states' AND COLUMN_NAME IN ('goals_seen', 'goal_wait_home', 'goal_wait_away',
        'goal_wait_since', 'goal_wait_fetched_at', 'red_cards_seen'))
    OR (TABLE_NAME = 'push_events' AND COLUMN_NAME IN ('scorers', 'dry_run')))
ORDER BY TABLE_NAME, COLUMN_NAME;
SELECT CONSTRAINT_NAME, CHECK_CLAUSE FROM information_schema.CHECK_CONSTRAINTS
WHERE CONSTRAINT_SCHEMA = DATABASE() AND CONSTRAINT_NAME = 'ck_push_events_type';
SELECT COUNT(*) AS push_devices FROM push_devices;
SELECT COUNT(*) AS push_match_states FROM push_match_states;
SELECT COUNT(*) AS push_events FROM push_events;
SELECT COUNT(*) AS push_deliveries FROM push_deliveries;
