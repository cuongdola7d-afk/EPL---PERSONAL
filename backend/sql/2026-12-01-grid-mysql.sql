-- Production MySQL 8 migration for Minigame "Lưới cầu thủ 3x3" (Daily Grid).
-- DO NOT run automatically; review and backup Aiven before applying.

CREATE TABLE IF NOT EXISTS grid_puzzles (
    id CHAR(36) NOT NULL PRIMARY KEY,
    puzzle_date DATE NOT NULL,
    puzzle_number INT NOT NULL,
    row_club_0 INT NOT NULL,
    row_club_1 INT NOT NULL,
    row_club_2 INT NOT NULL,
    col_0_type VARCHAR(16) NOT NULL,
    col_0_code VARCHAR(60) NOT NULL,
    col_1_type VARCHAR(16) NOT NULL,
    col_1_code VARCHAR(60) NOT NULL,
    col_2_type VARCHAR(16) NOT NULL,
    col_2_code VARCHAR(60) NOT NULL,
    combo_signature VARCHAR(255) NOT NULL,
    answers_json MEDIUMTEXT NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    UNIQUE KEY uk_grid_puzzles_date (puzzle_date),
    UNIQUE KEY uk_grid_puzzles_number (puzzle_number),
    CONSTRAINT fk_grid_puzzles_club_0 FOREIGN KEY (row_club_0) REFERENCES clubs(id),
    CONSTRAINT fk_grid_puzzles_club_1 FOREIGN KEY (row_club_1) REFERENCES clubs(id),
    CONSTRAINT fk_grid_puzzles_club_2 FOREIGN KEY (row_club_2) REFERENCES clubs(id),
    CHECK (puzzle_number >= 1),
    CHECK (col_0_type IN ('COUNTRY', 'REGION')),
    CHECK (col_1_type IN ('COUNTRY', 'REGION')),
    CHECK (col_2_type IN ('COUNTRY', 'REGION'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS grid_plays (
    id CHAR(36) NOT NULL PRIMARY KEY,
    puzzle_id CHAR(36) NOT NULL,
    account_id BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL,
    guess_count INT NOT NULL DEFAULT 0,
    wrong_count INT NOT NULL DEFAULT 0,
    started_at TIMESTAMP(6) NOT NULL,
    finished_at TIMESTAMP(6) NULL,
    UNIQUE KEY uk_grid_plays_puzzle_account (puzzle_id, account_id),
    INDEX grid_plays_account_idx (account_id, status),
    CONSTRAINT fk_grid_plays_puzzle FOREIGN KEY (puzzle_id) REFERENCES grid_puzzles(id),
    CONSTRAINT fk_grid_plays_account FOREIGN KEY (account_id) REFERENCES accounts(id),
    CHECK (status IN ('IN_PROGRESS', 'COMPLETED', 'GAVE_UP')),
    CHECK (guess_count >= 0),
    CHECK (wrong_count >= 0),
    CHECK ((status = 'IN_PROGRESS' AND finished_at IS NULL)
        OR (status IN ('COMPLETED', 'GAVE_UP') AND finished_at IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS grid_play_cells (
    play_id CHAR(36) NOT NULL,
    puzzle_id CHAR(36) NOT NULL,
    cell_index INT NOT NULL,
    player_id INT NOT NULL,
    filled_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (play_id, cell_index),
    UNIQUE KEY uk_grid_play_cells_play_player (play_id, player_id),
    INDEX grid_play_cells_rarity_idx (puzzle_id, cell_index, player_id),
    CONSTRAINT fk_grid_play_cells_play FOREIGN KEY (play_id) REFERENCES grid_plays(id),
    CONSTRAINT fk_grid_play_cells_puzzle FOREIGN KEY (puzzle_id) REFERENCES grid_puzzles(id),
    CONSTRAINT fk_grid_play_cells_player FOREIGN KEY (player_id) REFERENCES players(id),
    CHECK (cell_index BETWEEN 0 AND 8)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
