-- Minigame "Lưới cầu thủ 3x3" (Daily Grid) schema for local/H2.

CREATE TABLE IF NOT EXISTS grid_puzzles (
    id CHAR(36) PRIMARY KEY,
    puzzle_date DATE NOT NULL UNIQUE,
    puzzle_number INTEGER NOT NULL UNIQUE CHECK (puzzle_number >= 1),
    row_club_0 INTEGER NOT NULL REFERENCES clubs(id),
    row_club_1 INTEGER NOT NULL REFERENCES clubs(id),
    row_club_2 INTEGER NOT NULL REFERENCES clubs(id),
    col_0_type VARCHAR(16) NOT NULL CHECK (col_0_type IN ('COUNTRY', 'REGION')),
    col_0_code VARCHAR(60) NOT NULL,
    col_1_type VARCHAR(16) NOT NULL CHECK (col_1_type IN ('COUNTRY', 'REGION')),
    col_1_code VARCHAR(60) NOT NULL,
    col_2_type VARCHAR(16) NOT NULL CHECK (col_2_type IN ('COUNTRY', 'REGION')),
    col_2_code VARCHAR(60) NOT NULL,
    combo_signature VARCHAR(255) NOT NULL,
    answers_json TEXT NOT NULL,
    created_at TIMESTAMP(6) NOT NULL
);

CREATE TABLE IF NOT EXISTS grid_plays (
    id CHAR(36) PRIMARY KEY,
    puzzle_id CHAR(36) NOT NULL REFERENCES grid_puzzles(id),
    account_id BIGINT NOT NULL REFERENCES accounts(id),
    status VARCHAR(16) NOT NULL CHECK (status IN ('IN_PROGRESS', 'COMPLETED', 'GAVE_UP')),
    guess_count INTEGER NOT NULL DEFAULT 0 CHECK (guess_count >= 0),
    wrong_count INTEGER NOT NULL DEFAULT 0 CHECK (wrong_count >= 0),
    started_at TIMESTAMP(6) NOT NULL,
    finished_at TIMESTAMP(6),
    UNIQUE (puzzle_id, account_id),
    CHECK ((status = 'IN_PROGRESS' AND finished_at IS NULL)
        OR (status IN ('COMPLETED', 'GAVE_UP') AND finished_at IS NOT NULL))
);

CREATE TABLE IF NOT EXISTS grid_play_cells (
    play_id CHAR(36) NOT NULL REFERENCES grid_plays(id),
    puzzle_id CHAR(36) NOT NULL REFERENCES grid_puzzles(id),
    cell_index INTEGER NOT NULL CHECK (cell_index BETWEEN 0 AND 8),
    player_id INTEGER NOT NULL REFERENCES players(id),
    filled_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (play_id, cell_index),
    UNIQUE (play_id, player_id)
);

CREATE INDEX IF NOT EXISTS grid_puzzles_date_idx ON grid_puzzles(puzzle_date);
CREATE INDEX IF NOT EXISTS grid_plays_account_idx ON grid_plays(account_id, status);
CREATE INDEX IF NOT EXISTS grid_play_cells_rarity_idx ON grid_play_cells(puzzle_id, cell_index, player_id);
