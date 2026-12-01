package com.premierhub.minigame.grid;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

public final class GridData {
    private GridData() { }

    public enum ColumnType { COUNTRY, REGION }

    public enum PlayStatus { IN_PROGRESS, COMPLETED, GAVE_UP }

    public record ClubInfo(int id, String name, String code) { }

    public record ColumnSpec(ColumnType type, String code, String label, List<String> countries) {
        public String key() {
            return type.name() + ":" + code;
        }
    }

    public record Candidate(int playerId, String name, int clubId, String nationality,
                            Integer shirtNumber, Integer fc27Overall) { }

    public record PlayerSummary(int playerId, String name, int clubId, String nationality,
                                Integer shirtNumber, Integer fc27Overall) { }

    public record Puzzle(String id, LocalDate puzzleDate, int puzzleNumber,
                         List<ClubInfo> rows, List<ColumnSpec> cols,
                         String comboSignature, List<Set<Integer>> cellAnswers,
                         Instant createdAt) { }

    public record Play(String id, String puzzleId, long accountId, PlayStatus status,
                       int guessCount, int wrongCount, Instant startedAt, Instant finishedAt) { }

    public record PlayCell(String playId, String puzzleId, int cellIndex, int playerId, Instant filledAt) { }

    public record InfoView(boolean enabled, Integer puzzleNumber, LocalDate date,
                           Instant nextAt, Instant serverTime) { }

    public record FilledCellView(int cellIndex, int playerId, String name, Integer shirtNumber,
                                 String nationality, int rarityPct) { }

    public record SamplePlayerView(int playerId, String name, Integer shirtNumber,
                                   String nationality, Integer fc27Overall) { }

    public record CellSummaryView(int cellIndex, int answerCount, SamplePlayerView samplePlayer) { }

    public record RarestPickView(int cellIndex, int playerId, String name, int rarityPct) { }

    public record TodayView(int puzzleNumber, LocalDate date, Instant nextAt, Instant serverTime,
                            List<ClubInfo> rows, List<ColumnSpec> cols,
                            PlayStatus status, int guessCount, int wrongCount,
                            List<FilledCellView> filledCells,
                            Integer rarityScore, RarestPickView rarestPick,
                            List<CellSummaryView> cellSummaries) { }

    public record GuessResultView(boolean correct, String reason, Integer cellIndex,
                                  Integer rarityPct, TodayView today) { }

    public record StatsView(int gamesPlayed, int completedGames, int perfectGames,
                            Integer bestRarityScore) { }
}
