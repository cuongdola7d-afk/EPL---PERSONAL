-- Read-only preflight for the push_* tables (Web Push "Theo dõi đội và thông báo đẩy", 2026/27).
-- Execute only against a separately confirmed database target before applying 2026-12-23-push-mysql.sql.
SET time_zone = '+00:00';
SELECT VERSION() AS server_version, DATABASE() AS database_name,
       @@session.time_zone AS session_time_zone, UTC_TIMESTAMP() AS utc_now;

-- TiDB only: must be 1, otherwise the CHECK constraints (status values, ACTIVE needs keys) are not enforced.
SELECT @@tidb_enable_check_constraint AS tidb_enable_check_constraint;

-- TiDB only: foreign keys are enforced only when this is 1 (default ON since v6.6).
SELECT @@foreign_key_checks AS foreign_key_checks;

-- Confirm parent key types and engines (fixtures.id and clubs.id INTEGER).
SELECT t.TABLE_NAME, t.ENGINE, c.COLUMN_NAME, c.COLUMN_TYPE, c.IS_NULLABLE
FROM information_schema.TABLES t
JOIN information_schema.COLUMNS c ON c.TABLE_SCHEMA = t.TABLE_SCHEMA AND c.TABLE_NAME = t.TABLE_NAME
WHERE t.TABLE_SCHEMA = DATABASE()
  AND c.COLUMN_NAME = 'id'
  AND t.TABLE_NAME IN ('fixtures', 'clubs')
ORDER BY t.TABLE_NAME;

-- Expected: 0 rows before the migration.
SELECT TABLE_NAME FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('push_devices', 'push_club_follows', 'push_match_bells',
    'push_match_states', 'push_events', 'push_deliveries');

-- Kickoff times the detector reads (must be ISO-8601 UTC such as 2026-12-26T15:00:00Z).
SELECT COUNT(*) AS fixtures_2026, SUM(p.kickoff_utc IS NULL) AS fixtures_without_kickoff
FROM fixtures f LEFT JOIN football_data_fixtures p ON p.fixture_id = f.id
WHERE f.league_id = 39 AND f.season_year = 2026;

-- Baseline counts of existing tables (must remain unchanged after the migration).
SELECT COUNT(*) AS existing_fixtures_2026 FROM fixtures WHERE league_id = 39 AND season_year = 2026;
SELECT COUNT(*) AS existing_clubs FROM clubs;
SELECT COUNT(*) AS existing_fan_rating_ballots FROM fan_rating_ballots;
