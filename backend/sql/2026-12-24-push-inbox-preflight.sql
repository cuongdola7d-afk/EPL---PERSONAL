-- Read-only preflight for 2026-12-24-push-inbox-mysql.sql. Run it on the production connection and check every
-- line before the migration. It writes nothing.
SET time_zone = '+00:00';

-- 1. The right database: expected db = defaultdb and a version containing TiDB.
SELECT DATABASE() AS db, VERSION() AS version;

-- 2. CHECK constraints are enforced: expected 1 (ON).
SELECT @@GLOBAL.tidb_enable_check_constraint AS check_constraints_enforced;

-- 3. The six push tables of 2026-12-23-push-mysql.sql exist: expected 6.
SELECT COUNT(*) AS push_tables FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('push_devices', 'push_club_follows', 'push_match_bells',
    'push_match_states', 'push_events', 'push_deliveries');

-- 4. New columns already there (0 before the first run, 11 after it; both are fine, the migration is re-runnable).
SELECT COUNT(*) AS new_columns_present FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND (
    (TABLE_NAME = 'push_devices' AND COLUMN_NAME IN ('red_cards_enabled', 'inbox_seen_at', 'inbox_seen_event_id'))
    OR (TABLE_NAME = 'push_match_states' AND COLUMN_NAME IN ('goals_seen', 'goal_wait_home', 'goal_wait_away',
        'goal_wait_since', 'goal_wait_fetched_at', 'red_cards_seen'))
    OR (TABLE_NAME = 'push_events' AND COLUMN_NAME IN ('scorers', 'dry_run')));

-- 5. The current type CHECK (before: no RED_CARD).
SELECT CONSTRAINT_NAME, CHECK_CLAUSE FROM information_schema.CHECK_CONSTRAINTS
WHERE CONSTRAINT_SCHEMA = DATABASE() AND CONSTRAINT_NAME = 'ck_push_events_type';

-- 6. Every stored event type is one the new CHECK accepts: expected 0.
SELECT COUNT(*) AS events_with_other_type FROM push_events
WHERE type NOT IN ('KICKOFF', 'GOAL', 'GOAL_CANCELLED', 'RED_CARD', 'FULL_TIME', 'TEST');

-- 7. Row counts to compare after the migration (must be unchanged).
SELECT COUNT(*) AS push_devices FROM push_devices;
SELECT COUNT(*) AS push_match_states FROM push_match_states;
SELECT COUNT(*) AS push_events FROM push_events;
SELECT COUNT(*) AS push_deliveries FROM push_deliveries;
