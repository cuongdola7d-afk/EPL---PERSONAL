-- Production MySQL 8.0.17+ / TiDB v8.5.3 migration for "Fan chấm điểm" (2026/27).
-- Additive only: creates fan_rating_ballots and fan_rating_scores; does not touch existing tables.
-- Requires fixtures.id INTEGER, clubs.id INTEGER, players.id INTEGER, accounts.id BIGINT.
-- TiDB: CHECK constraints are only enforced with tidb_enable_check_constraint = ON (verify with the preflight).
-- All DATETIME(6) values are UTC. Safe to re-run (idempotent). Run 2026-12-23-fan-ratings-preflight.sql first.
SET time_zone = '+00:00';

CREATE TABLE IF NOT EXISTS fan_rating_ballots (
    id BIGINT NOT NULL AUTO_INCREMENT,
    fixture_id INTEGER NOT NULL,
    club_id INTEGER NOT NULL,
    account_id BIGINT NULL,
    guest_key CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    locked_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    -- Duplicate protection is the unique keys (no read-then-write); both also serve
    -- aggregation by (fixture_id, club_id) through their common prefix.
    UNIQUE KEY uk_fan_rating_ballots_account (fixture_id, club_id, account_id),
    UNIQUE KEY uk_fan_rating_ballots_guest (fixture_id, club_id, guest_key),
    KEY fan_rating_ballots_account_idx (account_id),
    KEY fan_rating_ballots_guest_idx (guest_key),
    CONSTRAINT fk_fan_rating_ballots_fixture FOREIGN KEY (fixture_id) REFERENCES fixtures(id),
    CONSTRAINT fk_fan_rating_ballots_club FOREIGN KEY (club_id) REFERENCES clubs(id),
    CONSTRAINT fk_fan_rating_ballots_account FOREIGN KEY (account_id) REFERENCES accounts(id),
    CONSTRAINT ck_fan_rating_ballots_owner CHECK (account_id IS NOT NULL OR guest_key IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS fan_rating_scores (
    ballot_id BIGINT NOT NULL,
    player_id INTEGER NOT NULL,
    score DECIMAL(3,1) NOT NULL,
    PRIMARY KEY (ballot_id, player_id),
    KEY fan_rating_scores_player_idx (player_id),
    CONSTRAINT fk_fan_rating_scores_ballot FOREIGN KEY (ballot_id) REFERENCES fan_rating_ballots(id),
    CONSTRAINT fk_fan_rating_scores_player FOREIGN KEY (player_id) REFERENCES players(id),
    CONSTRAINT ck_fan_rating_scores_range CHECK (score BETWEEN 1.0 AND 10.0 AND score * 2 = FLOOR(score * 2))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- Verification (expected: both tables present, 0 rows).
SELECT TABLE_NAME, ENGINE, TABLE_COLLATION FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('fan_rating_ballots', 'fan_rating_scores')
ORDER BY TABLE_NAME;
SELECT COUNT(*) AS fan_rating_ballots FROM fan_rating_ballots;
SELECT COUNT(*) AS fan_rating_scores FROM fan_rating_scores;
