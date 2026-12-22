-- "Fan chấm điểm" (2026/27) schema for local/H2. Production uses backend/sql/2026-12-23-fan-ratings-mysql.sql.
-- One ballot = one rater (account or guest browser), one fixture, one club. Locked ballots are never updated.
-- guest_key is HMAC-SHA-256(server secret, guest cookie) in hex; the raw cookie value is never stored.

CREATE TABLE IF NOT EXISTS fan_rating_ballots (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    fixture_id INTEGER NOT NULL,
    club_id INTEGER NOT NULL,
    account_id BIGINT,
    guest_key CHAR(64),
    locked_at TIMESTAMP(6) NOT NULL,
    -- Also serves aggregation by (fixture_id, club_id): both unique keys start with that prefix.
    CONSTRAINT uk_fan_rating_ballots_account UNIQUE (fixture_id, club_id, account_id),
    CONSTRAINT uk_fan_rating_ballots_guest UNIQUE (fixture_id, club_id, guest_key),
    CONSTRAINT fk_fan_rating_ballots_fixture FOREIGN KEY (fixture_id) REFERENCES fixtures(id),
    CONSTRAINT fk_fan_rating_ballots_club FOREIGN KEY (club_id) REFERENCES clubs(id),
    CONSTRAINT fk_fan_rating_ballots_account FOREIGN KEY (account_id) REFERENCES accounts(id),
    CONSTRAINT ck_fan_rating_ballots_owner CHECK (account_id IS NOT NULL OR guest_key IS NOT NULL)
);

CREATE INDEX IF NOT EXISTS fan_rating_ballots_account_idx ON fan_rating_ballots (account_id);
CREATE INDEX IF NOT EXISTS fan_rating_ballots_guest_idx ON fan_rating_ballots (guest_key);

CREATE TABLE IF NOT EXISTS fan_rating_scores (
    ballot_id BIGINT NOT NULL,
    player_id INTEGER NOT NULL,
    score DECIMAL(3,1) NOT NULL,
    PRIMARY KEY (ballot_id, player_id),
    CONSTRAINT fk_fan_rating_scores_ballot FOREIGN KEY (ballot_id) REFERENCES fan_rating_ballots(id),
    CONSTRAINT fk_fan_rating_scores_player FOREIGN KEY (player_id) REFERENCES players(id),
    CONSTRAINT ck_fan_rating_scores_range CHECK (score BETWEEN 1.0 AND 10.0 AND score * 2 = FLOOR(score * 2))
);
