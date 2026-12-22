-- Read-only preflight for fan_rating_ballots / fan_rating_scores ("Fan chấm điểm", 2026/27).
-- Execute only against a separately confirmed database target before applying 2026-12-23-fan-ratings-mysql.sql.
SET time_zone = '+00:00';
SELECT VERSION() AS server_version, DATABASE() AS database_name,
       @@session.time_zone AS session_time_zone, UTC_TIMESTAMP() AS utc_now;

-- TiDB only: must be 1, otherwise the CHECK constraints (score range/step, ballot owner) are not enforced.
SELECT @@tidb_enable_check_constraint AS tidb_enable_check_constraint;

-- Confirm parent key types and engines (fixtures/clubs/players.id INTEGER, accounts.id BIGINT).
SELECT t.TABLE_NAME, t.ENGINE, c.COLUMN_NAME, c.COLUMN_TYPE, c.IS_NULLABLE
FROM information_schema.TABLES t
JOIN information_schema.COLUMNS c ON c.TABLE_SCHEMA = t.TABLE_SCHEMA AND c.TABLE_NAME = t.TABLE_NAME
WHERE t.TABLE_SCHEMA = DATABASE()
  AND c.COLUMN_NAME = 'id'
  AND t.TABLE_NAME IN ('fixtures', 'clubs', 'players', 'accounts')
ORDER BY t.TABLE_NAME;

-- Expected: 0 rows before the migration.
SELECT TABLE_NAME FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('fan_rating_ballots', 'fan_rating_scores');

-- Baseline counts of existing tables (must remain unchanged after the migration).
SELECT COUNT(*) AS existing_fixtures_2026 FROM fixtures WHERE league_id = 39 AND season_year = 2026;
SELECT COUNT(*) AS existing_manual_match_stats FROM manual_fixture_player_stats;
SELECT COUNT(*) AS existing_fpl_provisional_stats FROM fpl_provisional_player_stats;
SELECT COUNT(*) AS existing_accounts FROM accounts;
