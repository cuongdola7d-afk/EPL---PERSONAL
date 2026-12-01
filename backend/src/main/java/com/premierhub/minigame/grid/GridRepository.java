package com.premierhub.minigame.grid;

import com.premierhub.minigame.grid.GridData.Candidate;
import com.premierhub.minigame.grid.GridData.ClubInfo;
import com.premierhub.minigame.grid.GridData.ColumnSpec;
import com.premierhub.minigame.grid.GridData.ColumnType;
import com.premierhub.minigame.grid.GridData.Play;
import com.premierhub.minigame.grid.GridData.PlayCell;
import com.premierhub.minigame.grid.GridData.PlayStatus;
import com.premierhub.minigame.grid.GridData.PlayerSummary;
import com.premierhub.minigame.grid.GridData.Puzzle;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Repository
@ConditionalOnProperty(name = "premierhub.grid.enabled", havingValue = "true")
public class GridRepository {
    private static final int LEAGUE_ID = 39;
    private static final int SEASON_YEAR = 2026;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public GridRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public List<ClubInfo> loadSeasonClubs() {
        return jdbc.query("""
                SELECT c.id, c.name
                FROM season_clubs sc
                JOIN clubs c ON c.id = sc.club_id
                WHERE sc.league_id = ? AND sc.season_year = ?
                ORDER BY c.id
                """, (rs, row) -> {
            int id = rs.getInt("id");
            String name = rs.getString("name");
            return new ClubInfo(id, name, GridCriteria.clubCode(name));
        }, LEAGUE_ID, SEASON_YEAR);
    }

    public List<Candidate> loadCandidatesOnDate(LocalDate asOf) {
        Date sqlDate = Date.valueOf(asOf);
        return jdbc.query("""
                SELECT mem.player_id, p.name, mem.club_id, prof.nationality,
                       prof.shirt_number, prof.fc27_overall
                FROM manual_player_memberships mem
                JOIN players p ON p.id = mem.player_id
                JOIN player_season_profiles prof
                  ON prof.league_id = mem.league_id
                 AND prof.season_year = mem.season_year
                 AND prof.player_id = mem.player_id
                 AND prof.club_id = mem.club_id
                WHERE mem.league_id = ? AND mem.season_year = ?
                  AND mem.start_date <= ?
                  AND (mem.end_date IS NULL OR mem.end_date > ?)
                  AND prof.nationality IS NOT NULL
                  AND TRIM(prof.nationality) <> ''
                ORDER BY mem.player_id
                """, (rs, row) -> new Candidate(
                rs.getInt("player_id"),
                rs.getString("name"),
                rs.getInt("club_id"),
                GridCriteria.normalizeNationality(rs.getString("nationality")),
                rs.getObject("shirt_number", Integer.class),
                rs.getObject("fc27_overall", Integer.class)
        ), LEAGUE_ID, SEASON_YEAR, sqlDate, sqlDate);
    }

    public boolean playerExists(int playerId) {
        Integer cnt = jdbc.queryForObject("SELECT COUNT(*) FROM players WHERE id = ?", Integer.class, playerId);
        return cnt != null && cnt > 0;
    }

    public Set<Integer> activeClubIdsForPlayerOnDate(int playerId, LocalDate asOf) {
        Date sqlDate = Date.valueOf(asOf);
        return new HashSet<>(jdbc.queryForList("""
                SELECT club_id
                FROM manual_player_memberships
                WHERE league_id = ? AND season_year = ? AND player_id = ?
                  AND start_date <= ?
                  AND (end_date IS NULL OR end_date > ?)
                """, Integer.class, LEAGUE_ID, SEASON_YEAR, playerId, sqlDate, sqlDate));
    }

    public Map<Integer, PlayerSummary> loadPlayerSummaries(Collection<Integer> playerIds, LocalDate asOf) {
        if (playerIds == null || playerIds.isEmpty()) {
            return Map.of();
        }
        List<Integer> unique = playerIds.stream().distinct().toList();
        String placeholders = unique.stream().map(ignored -> "?").collect(Collectors.joining(","));
        Date sqlDate = Date.valueOf(asOf);
        List<Object> params = new ArrayList<>();
        params.add(LEAGUE_ID);
        params.add(SEASON_YEAR);
        params.add(sqlDate);
        params.add(sqlDate);
        params.addAll(unique);

        Map<Integer, PlayerSummary> result = new LinkedHashMap<>();
        jdbc.query("""
                SELECT p.id AS player_id, p.name,
                       COALESCE(mem.club_id, prof.club_id, 0) AS club_id,
                       prof.nationality, prof.shirt_number, prof.fc27_overall
                FROM players p
                LEFT JOIN manual_player_memberships mem
                  ON mem.league_id = ? AND mem.season_year = ? AND mem.player_id = p.id
                 AND mem.start_date <= ?
                 AND (mem.end_date IS NULL OR mem.end_date > ?)
                LEFT JOIN player_season_profiles prof
                  ON prof.league_id = 39 AND prof.season_year = 2026
                 AND prof.player_id = p.id
                 AND (mem.club_id IS NULL OR prof.club_id = mem.club_id)
                WHERE p.id IN (%s)
                ORDER BY p.id
                """.formatted(placeholders), rs -> {
            int pid = rs.getInt("player_id");
            result.putIfAbsent(pid, new PlayerSummary(
                    pid,
                    rs.getString("name"),
                    rs.getInt("club_id"),
                    GridCriteria.normalizeNationality(rs.getString("nationality")),
                    rs.getObject("shirt_number", Integer.class),
                    rs.getObject("fc27_overall", Integer.class)
            ));
        }, params.toArray());
        return result;
    }

    public Optional<Puzzle> findPuzzleByDate(LocalDate puzzleDate) {
        List<Puzzle> list = jdbc.query("""
                SELECT gp.id, gp.puzzle_date, gp.puzzle_number,
                       gp.row_club_0, c0.name AS club_name_0,
                       gp.row_club_1, c1.name AS club_name_1,
                       gp.row_club_2, c2.name AS club_name_2,
                       gp.col_0_type, gp.col_0_code,
                       gp.col_1_type, gp.col_1_code,
                       gp.col_2_type, gp.col_2_code,
                       gp.combo_signature, gp.answers_json, gp.created_at
                FROM grid_puzzles gp
                JOIN clubs c0 ON c0.id = gp.row_club_0
                JOIN clubs c1 ON c1.id = gp.row_club_1
                JOIN clubs c2 ON c2.id = gp.row_club_2
                WHERE gp.puzzle_date = ?
                """, (rs, row) -> mapPuzzle(rs), Date.valueOf(puzzleDate));
        return list.stream().findFirst();
    }

    public List<GridPuzzleGenerator.RecentPuzzle> recentPuzzles(LocalDate beforeDate, int lookbackDays) {
        LocalDate fromDate = beforeDate.minusDays(lookbackDays);
        return jdbc.query("""
                SELECT puzzle_date,
                       row_club_0, row_club_1, row_club_2,
                       col_0_type, col_0_code,
                       col_1_type, col_1_code,
                       col_2_type, col_2_code,
                       combo_signature
                FROM grid_puzzles
                WHERE puzzle_date >= ? AND puzzle_date < ?
                ORDER BY puzzle_date DESC
                """, (rs, row) -> new GridPuzzleGenerator.RecentPuzzle(
                rs.getDate("puzzle_date").toLocalDate(),
                List.of(rs.getInt("row_club_0"), rs.getInt("row_club_1"), rs.getInt("row_club_2")),
                List.of(
                        rs.getString("col_0_type") + ":" + rs.getString("col_0_code"),
                        rs.getString("col_1_type") + ":" + rs.getString("col_1_code"),
                        rs.getString("col_2_type") + ":" + rs.getString("col_2_code")
                ),
                rs.getString("combo_signature")
        ), Date.valueOf(fromDate), Date.valueOf(beforeDate));
    }

    public Set<String> recentSignatures(LocalDate beforeDate, int lookbackDays) {
        LocalDate fromDate = beforeDate.minusDays(lookbackDays);
        return new HashSet<>(jdbc.queryForList("""
                SELECT combo_signature
                FROM grid_puzzles
                WHERE puzzle_date >= ? AND puzzle_date < ?
                """, String.class, Date.valueOf(fromDate), Date.valueOf(beforeDate)));
    }

    public int nextPuzzleNumber() {
        Integer next = jdbc.queryForObject(
                "SELECT COALESCE(MAX(puzzle_number), 0) + 1 FROM grid_puzzles", Integer.class);
        return next == null ? 1 : next;
    }

    public void insertPuzzle(Puzzle puzzle) {
        String answersJson = serializeAnswers(puzzle.cellAnswers());
        jdbc.update("""
                INSERT INTO grid_puzzles
                (id, puzzle_date, puzzle_number,
                 row_club_0, row_club_1, row_club_2,
                 col_0_type, col_0_code, col_1_type, col_1_code, col_2_type, col_2_code,
                 combo_signature, answers_json, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                puzzle.id(),
                Date.valueOf(puzzle.puzzleDate()),
                puzzle.puzzleNumber(),
                puzzle.rows().get(0).id(),
                puzzle.rows().get(1).id(),
                puzzle.rows().get(2).id(),
                puzzle.cols().get(0).type().name(),
                puzzle.cols().get(0).code(),
                puzzle.cols().get(1).type().name(),
                puzzle.cols().get(1).code(),
                puzzle.cols().get(2).type().name(),
                puzzle.cols().get(2).code(),
                puzzle.comboSignature(),
                answersJson,
                Timestamp.from(puzzle.createdAt()));
    }

    public Optional<Play> findPlay(String puzzleId, long accountId) {
        List<Play> list = jdbc.query("""
                SELECT id, puzzle_id, account_id, status, guess_count, wrong_count, started_at, finished_at
                FROM grid_plays
                WHERE puzzle_id = ? AND account_id = ?
                """, (rs, row) -> mapPlay(rs), puzzleId, accountId);
        return list.stream().findFirst();
    }

    public void insertPlay(Play play) {
        jdbc.update("""
                INSERT INTO grid_plays (id, puzzle_id, account_id, status, guess_count, wrong_count, started_at, finished_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                play.id(),
                play.puzzleId(),
                play.accountId(),
                play.status().name(),
                play.guessCount(),
                play.wrongCount(),
                Timestamp.from(play.startedAt()),
                play.finishedAt() == null ? null : Timestamp.from(play.finishedAt()));
    }

    public void updatePlay(Play play) {
        jdbc.update("""
                UPDATE grid_plays
                SET status = ?, guess_count = ?, wrong_count = ?, finished_at = ?
                WHERE id = ?
                """,
                play.status().name(),
                play.guessCount(),
                play.wrongCount(),
                play.finishedAt() == null ? null : Timestamp.from(play.finishedAt()),
                play.id());
    }

    public List<PlayCell> findPlayCells(String playId) {
        return jdbc.query("""
                SELECT play_id, puzzle_id, cell_index, player_id, filled_at
                FROM grid_play_cells
                WHERE play_id = ?
                ORDER BY cell_index
                """, (rs, row) -> new PlayCell(
                rs.getString("play_id"),
                rs.getString("puzzle_id"),
                rs.getInt("cell_index"),
                rs.getInt("player_id"),
                rs.getTimestamp("filled_at").toInstant()
        ), playId);
    }

    public void insertPlayCell(PlayCell cell) {
        jdbc.update("""
                INSERT INTO grid_play_cells (play_id, puzzle_id, cell_index, player_id, filled_at)
                VALUES (?, ?, ?, ?, ?)
                """,
                cell.playId(),
                cell.puzzleId(),
                cell.cellIndex(),
                cell.playerId(),
                Timestamp.from(cell.filledAt()));
    }

    /**
     * Single indexed query returning cell_index -> (player_id -> pick_count) for a puzzle.
     */
    public Map<Integer, Map<Integer, Integer>> cellPickCounts(String puzzleId) {
        Map<Integer, Map<Integer, Integer>> counts = new HashMap<>();
        jdbc.query("""
                SELECT cell_index, player_id, COUNT(*) AS cnt
                FROM grid_play_cells
                WHERE puzzle_id = ?
                GROUP BY cell_index, player_id
                """, rs -> {
            int cellIdx = rs.getInt("cell_index");
            int playerId = rs.getInt("player_id");
            int cnt = rs.getInt("cnt");
            counts.computeIfAbsent(cellIdx, ignored -> new HashMap<>()).put(playerId, cnt);
        }, puzzleId);
        return counts;
    }

    public List<Play> findFinishedPlaysForAccount(long accountId) {
        return jdbc.query("""
                SELECT id, puzzle_id, account_id, status, guess_count, wrong_count, started_at, finished_at
                FROM grid_plays
                WHERE account_id = ? AND status IN ('COMPLETED', 'GAVE_UP')
                ORDER BY started_at
                """, (rs, row) -> mapPlay(rs), accountId);
    }

    private Puzzle mapPuzzle(java.sql.ResultSet rs) throws java.sql.SQLException {
        List<ClubInfo> rows = List.of(
                clubInfo(rs.getInt("row_club_0"), rs.getString("club_name_0")),
                clubInfo(rs.getInt("row_club_1"), rs.getString("club_name_1")),
                clubInfo(rs.getInt("row_club_2"), rs.getString("club_name_2"))
        );
        List<ColumnSpec> cols = List.of(
                GridCriteria.fromStored(ColumnType.valueOf(rs.getString("col_0_type")), rs.getString("col_0_code")),
                GridCriteria.fromStored(ColumnType.valueOf(rs.getString("col_1_type")), rs.getString("col_1_code")),
                GridCriteria.fromStored(ColumnType.valueOf(rs.getString("col_2_type")), rs.getString("col_2_code"))
        );
        return new Puzzle(
                rs.getString("id"),
                rs.getDate("puzzle_date").toLocalDate(),
                rs.getInt("puzzle_number"),
                rows,
                cols,
                rs.getString("combo_signature"),
                deserializeAnswers(rs.getString("answers_json")),
                rs.getTimestamp("created_at").toInstant()
        );
    }

    private static ClubInfo clubInfo(int id, String name) {
        return new ClubInfo(id, name, GridCriteria.clubCode(name));
    }

    private static Play mapPlay(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp fin = rs.getTimestamp("finished_at");
        return new Play(
                rs.getString("id"),
                rs.getString("puzzle_id"),
                rs.getLong("account_id"),
                PlayStatus.valueOf(rs.getString("status")),
                rs.getInt("guess_count"),
                rs.getInt("wrong_count"),
                rs.getTimestamp("started_at").toInstant(),
                fin == null ? null : fin.toInstant()
        );
    }

    private String serializeAnswers(List<Set<Integer>> cellAnswers) {
        List<List<Integer>> lists = cellAnswers.stream()
                .map(s -> s.stream().sorted().toList())
                .toList();
        return objectMapper.writeValueAsString(lists);
    }

    private List<Set<Integer>> deserializeAnswers(String json) {
        JsonNode root = objectMapper.readTree(json);
        if (root == null || !root.isArray() || root.size() != 9) {
            throw new IllegalStateException("Corrupt grid_puzzles.answers_json");
        }
        List<Set<Integer>> cells = new ArrayList<>(9);
        for (int i = 0; i < 9; i++) {
            JsonNode arr = root.get(i);
            Set<Integer> ids = new LinkedHashSet<>();
            if (arr != null && arr.isArray()) {
                for (JsonNode item : arr) {
                    ids.add(item.asInt());
                }
            }
            cells.add(Collections.unmodifiableSet(ids));
        }
        return List.copyOf(cells);
    }
}
