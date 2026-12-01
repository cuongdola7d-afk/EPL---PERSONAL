-- Production MySQL 8.0.17+ migration for Minigame "Lưới cầu thủ 3x3" (Daily Grid).
-- Additive only: creates grid_puzzles, grid_plays, grid_play_cells; does not touch existing tables.
-- Requires accounts.id BIGINT signed, clubs.id INTEGER, players.id INTEGER, InnoDB.
-- All DATETIME(6) values are UTC. Safe to re-run (idempotent).
SET time_zone = '+00:00';

CREATE TABLE IF NOT EXISTS grid_puzzles (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    puzzle_date DATE NOT NULL,
    puzzle_number INTEGER NOT NULL,
    row_club_0 INTEGER NOT NULL,
    row_club_1 INTEGER NOT NULL,
    row_club_2 INTEGER NOT NULL,
    col_0_type VARCHAR(16) NOT NULL,
    col_0_code VARCHAR(60) NOT NULL,
    col_1_type VARCHAR(16) NOT NULL,
    col_1_code VARCHAR(60) NOT NULL,
    col_2_type VARCHAR(16) NOT NULL,
    col_2_code VARCHAR(60) NOT NULL,
    combo_signature VARCHAR(255) NOT NULL,
    answers_json MEDIUMTEXT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_grid_puzzles_date (puzzle_date),
    UNIQUE KEY uk_grid_puzzles_number (puzzle_number),
    KEY grid_puzzles_sig_date_idx (combo_signature, puzzle_date),
    CONSTRAINT fk_grid_puzzles_club_0 FOREIGN KEY (row_club_0) REFERENCES clubs(id),
    CONSTRAINT fk_grid_puzzles_club_1 FOREIGN KEY (row_club_1) REFERENCES clubs(id),
    CONSTRAINT fk_grid_puzzles_club_2 FOREIGN KEY (row_club_2) REFERENCES clubs(id),
    CONSTRAINT ck_grid_puzzles_number_pos CHECK (puzzle_number >= 1),
    CONSTRAINT ck_grid_puzzles_col0_type CHECK (col_0_type IN ('COUNTRY', 'REGION')),
    CONSTRAINT ck_grid_puzzles_col1_type CHECK (col_1_type IN ('COUNTRY', 'REGION')),
    CONSTRAINT ck_grid_puzzles_col2_type CHECK (col_2_type IN ('COUNTRY', 'REGION')),
    CONSTRAINT ck_grid_puzzles_answers_json CHECK (JSON_VALID(answers_json))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS grid_plays (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    puzzle_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    account_id BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL,
    guess_count INTEGER NOT NULL DEFAULT 0,
    wrong_count INTEGER NOT NULL DEFAULT 0,
    started_at DATETIME(6) NOT NULL,
    finished_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_grid_plays_puzzle_account (puzzle_id, account_id),
    KEY grid_plays_account_idx (account_id, status),
    CONSTRAINT fk_grid_plays_puzzle FOREIGN KEY (puzzle_id) REFERENCES grid_puzzles(id),
    CONSTRAINT fk_grid_plays_account FOREIGN KEY (account_id) REFERENCES accounts(id),
    CONSTRAINT ck_grid_plays_status CHECK (status IN ('IN_PROGRESS', 'COMPLETED', 'GAVE_UP')),
    CONSTRAINT ck_grid_plays_guess_count CHECK (guess_count >= 0),
    CONSTRAINT ck_grid_plays_wrong_count CHECK (wrong_count >= 0),
    CONSTRAINT ck_grid_plays_finished CHECK (
        (status = 'IN_PROGRESS' AND finished_at IS NULL)
        OR (status IN ('COMPLETED', 'GAVE_UP') AND finished_at IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS grid_play_cells (
    play_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    puzzle_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    cell_index INTEGER NOT NULL,
    player_id INTEGER NOT NULL,
    filled_at DATETIME(6) NOT NULL,
    PRIMARY KEY (play_id, cell_index),
    UNIQUE KEY uk_grid_play_cells_play_player (play_id, player_id),
    KEY grid_play_cells_rarity_idx (puzzle_id, cell_index, player_id),
    CONSTRAINT fk_grid_play_cells_play FOREIGN KEY (play_id) REFERENCES grid_plays(id),
    CONSTRAINT fk_grid_play_cells_puzzle FOREIGN KEY (puzzle_id) REFERENCES grid_puzzles(id),
    CONSTRAINT fk_grid_play_cells_player FOREIGN KEY (player_id) REFERENCES players(id),
    CONSTRAINT ck_grid_play_cells_index CHECK (cell_index BETWEEN 0 AND 8)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
