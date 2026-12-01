package com.premierhub.minigame.grid;

import com.premierhub.minigame.grid.GridData.Candidate;
import com.premierhub.minigame.grid.GridData.ClubInfo;
import com.premierhub.minigame.grid.GridData.ColumnSpec;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

public final class GridPuzzleGenerator {
    public static final int MIN_ANSWERS_PER_CELL = 1;
    public static final int MAX_SINGLE_ANSWER_CELLS = 2;
    private static final int NEVER_SEEN_COL_DAYS = 120;
    private static final int MAX_TRACKED_COL_DAYS = 90;
    private static final int NEVER_SEEN_CLUB_DAYS = 80;
    private static final int MAX_TRACKED_CLUB_DAYS = 60;
    private static final int TOP_POOL_SIZE = 12;

    public record RecentPuzzle(LocalDate puzzleDate,
                               List<Integer> clubIds,
                               List<String> colKeys,
                               String comboSignature) { }

    public record GeneratedGrid(List<ClubInfo> rows, List<ColumnSpec> cols,
                                String comboSignature, List<Set<Integer>> cellAnswers,
                                int minCellAnswers, int singleAnswerCells,
                                int totalValidCombinations) { }

    private record ValidCombo(int club0, int club1, int club2,
                              int col0, int col1, int col2,
                              String signature, int minCellAnswers,
                              int singleAnswerCells, int rotationScore) { }

    private GridPuzzleGenerator() { }

    public static Optional<GeneratedGrid> generate(LocalDate puzzleDate,
                                                   List<ClubInfo> allClubs,
                                                   List<Candidate> candidates,
                                                   List<RecentPuzzle> recentPuzzles) {
        List<ClubInfo> clubs = allClubs.stream()
                .sorted(Comparator.comparingInt(ClubInfo::id))
                .toList();
        if (clubs.size() < 3 || candidates.isEmpty()) {
            return Optional.empty();
        }

        Map<Integer, Integer> clubIndexById = new HashMap<>();
        for (int i = 0; i < clubs.size(); i++) {
            clubIndexById.put(clubs.get(i).id(), i);
        }

        // Collect all candidate columns: 3 regions + every nationality present in >= 3 clubs (>= 1 player each)
        List<ColumnSpec> columns = buildCandidateColumns(candidates, clubIndexById);
        if (columns.size() < 3) {
            return Optional.empty();
        }

        // Precompute answers[clubIdx][colIdx] = sorted set of valid player IDs
        int numClubs = clubs.size();
        int numCols = columns.size();
        @SuppressWarnings("unchecked")
        Set<Integer>[][] cellMap = new Set[numClubs][numCols];
        for (int r = 0; r < numClubs; r++) {
            for (int c = 0; c < numCols; c++) {
                cellMap[r][c] = new TreeSet<>();
            }
        }
        for (Candidate cand : candidates) {
            Integer r = clubIndexById.get(cand.clubId());
            if (r == null) continue;
            String nat = GridCriteria.normalizeNationality(cand.nationality());
            if (nat == null) continue;
            for (int c = 0; c < numCols; c++) {
                if (GridCriteria.matches(columns.get(c), nat)) {
                    cellMap[r][c].add(cand.playerId());
                }
            }
        }

        // Extract history constraints & recency maps from recentPuzzles (typically last 60 days)
        Set<String> recentSignatures = new HashSet<>();
        Set<Integer> yesterdayClubs = new HashSet<>();
        boolean yesterdayHadEngland = false;
        Map<Integer, Integer> clubDaysSince = new HashMap<>();
        Map<String, Integer> colDaysSince = new HashMap<>();

        LocalDate yesterday = puzzleDate.minusDays(1);
        if (recentPuzzles != null) {
            for (RecentPuzzle rp : recentPuzzles) {
                if (rp.comboSignature() != null) {
                    recentSignatures.add(rp.comboSignature());
                }
                int daysAgo = (int) Math.max(1, ChronoUnit.DAYS.between(rp.puzzleDate(), puzzleDate));
                boolean isYesterday = yesterday.equals(rp.puzzleDate());
                for (Integer cid : rp.clubIds()) {
                    clubDaysSince.merge(cid, daysAgo, Math::min);
                    if (isYesterday) yesterdayClubs.add(cid);
                }
                for (String colKey : rp.colKeys()) {
                    colDaysSince.merge(colKey, daysAgo, Math::min);
                    if (isYesterday && "COUNTRY:England".equalsIgnoreCase(colKey)) {
                        yesterdayHadEngland = true;
                    }
                }
            }
        }

        // Precompute recency score per club index and per column index
        int[] clubRecency = new int[numClubs];
        boolean[] clubBlockedYesterday = new boolean[numClubs];
        for (int r = 0; r < numClubs; r++) {
            int cid = clubs.get(r).id();
            clubBlockedYesterday[r] = yesterdayClubs.contains(cid);
            Integer d = clubDaysSince.get(cid);
            clubRecency[r] = d == null ? NEVER_SEEN_CLUB_DAYS : Math.min(d, MAX_TRACKED_CLUB_DAYS);
        }

        int[] colRecency = new int[numCols];
        boolean[] colIsEngland = new boolean[numCols];
        for (int c = 0; c < numCols; c++) {
            ColumnSpec spec = columns.get(c);
            colIsEngland[c] = GridCriteria.isEngland(spec);
            Integer d = colDaysSince.get(spec.key());
            colRecency[c] = d == null ? NEVER_SEEN_COL_DAYS : Math.min(d, MAX_TRACKED_COL_DAYS);
        }

        // Enumerate all valid (3 clubs, 3 columns) combinations satisfying:
        // - every cell >= 1 answer
        // - at most 2 cells have exactly 1 answer (remaining >= 2)
        // - max 1 England column
        // - no country + region containing it
        int totalValidCombinations = 0;
        List<ValidCombo> strictEligible = new ArrayList<>();
        List<ValidCombo> fallbackEligible = new ArrayList<>();

        for (int c0 = 0; c0 < numCols; c0++) {
            ColumnSpec col0 = columns.get(c0);
            int recC0 = colRecency[c0];
            boolean eng0 = colIsEngland[c0];
            for (int c1 = c0 + 1; c1 < numCols; c1++) {
                ColumnSpec col1 = columns.get(c1);
                if (GridCriteria.conflicts(col0, col1)) continue;
                int recC1 = colRecency[c1];
                boolean eng01 = eng0 || colIsEngland[c1];
                for (int c2 = c1 + 1; c2 < numCols; c2++) {
                    ColumnSpec col2 = columns.get(c2);
                    if (GridCriteria.conflicts(col0, col2) || GridCriteria.conflicts(col1, col2)) continue;
                    int engCount = (eng0 ? 1 : 0) + (colIsEngland[c1] ? 1 : 0) + (colIsEngland[c2] ? 1 : 0);
                    if (engCount > 1) continue;
                    boolean hasEngland = eng01 || colIsEngland[c2];
                    int recC2 = colRecency[c2];
                    int minColRec = Math.min(recC0, Math.min(recC1, recC2));
                    int colScore = recC0 + recC1 + recC2 + 2 * minColRec;

                    // Qualifying clubs for this column triple (each cell >= 1, and row has <= 2 single-answer cells)
                    int[] qual = new int[numClubs];
                    int[] qualSingles = new int[numClubs];
                    int[] qualMin = new int[numClubs];
                    int qualLen = 0;
                    for (int r = 0; r < numClubs; r++) {
                        int s0 = cellMap[r][c0].size();
                        if (s0 < MIN_ANSWERS_PER_CELL) continue;
                        int s1 = cellMap[r][c1].size();
                        if (s1 < MIN_ANSWERS_PER_CELL) continue;
                        int s2 = cellMap[r][c2].size();
                        if (s2 < MIN_ANSWERS_PER_CELL) continue;
                        int singles = (s0 == 1 ? 1 : 0) + (s1 == 1 ? 1 : 0) + (s2 == 1 ? 1 : 0);
                        if (singles > MAX_SINGLE_ANSWER_CELLS) continue;
                        qual[qualLen] = r;
                        qualSingles[qualLen] = singles;
                        qualMin[qualLen] = Math.min(s0, Math.min(s1, s2));
                        qualLen++;
                    }
                    if (qualLen < 3) continue;

                    List<ColumnSpec> colList = List.of(col0, col1, col2);
                    for (int i = 0; i < qualLen; i++) {
                        int r0 = qual[i];
                        int single0 = qualSingles[i];
                        int min0 = qualMin[i];
                        int recR0 = clubRecency[r0];
                        boolean blk0 = clubBlockedYesterday[r0];

                        for (int j = i + 1; j < qualLen; j++) {
                            int single01 = single0 + qualSingles[j];
                            if (single01 > MAX_SINGLE_ANSWER_CELLS) continue;
                            int r1 = qual[j];
                            int min01 = Math.min(min0, qualMin[j]);
                            int recR1 = clubRecency[r1];
                            boolean blk01 = blk0 || clubBlockedYesterday[r1];

                            for (int k = j + 1; k < qualLen; k++) {
                                int singleCount = single01 + qualSingles[k];
                                if (singleCount > MAX_SINGLE_ANSWER_CELLS) continue;
                                int r2 = qual[k];
                                totalValidCombinations++;

                                String sig = GridCriteria.comboSignature(
                                        List.of(clubs.get(r0).id(), clubs.get(r1).id(), clubs.get(r2).id()),
                                        colList);
                                if (recentSignatures.contains(sig)) continue;

                                int minCell = Math.min(min01, qualMin[k]);
                                int recR2 = clubRecency[r2];
                                int minClubRec = Math.min(recR0, Math.min(recR1, recR2));
                                int clubScore = recR0 + recR1 + recR2 + 2 * minClubRec;
                                int rotationScore = colScore * 3 + clubScore;

                                boolean blockedByYesterdayClub = blk01 || clubBlockedYesterday[r2];
                                boolean blockedByBackToBackEngland = yesterdayHadEngland && hasEngland;

                                ValidCombo combo = new ValidCombo(
                                        r0, r1, r2, c0, c1, c2, sig, minCell, singleCount, rotationScore);
                                if (!blockedByYesterdayClub && !blockedByBackToBackEngland) {
                                    strictEligible.add(combo);
                                } else {
                                    fallbackEligible.add(combo);
                                }
                            }
                        }
                    }
                }
            }
        }

        List<ValidCombo> eligible = !strictEligible.isEmpty() ? strictEligible : fallbackEligible;
        if (eligible.isEmpty()) {
            return Optional.empty();
        }

        // Sort by highest rotation score (least-recently-seen columns & clubs first), deterministic tie-break
        eligible.sort(Comparator.comparingInt(ValidCombo::rotationScore).reversed()
                .thenComparing(ValidCombo::signature));

        int topScore = eligible.get(0).rotationScore();
        // Keep a small deterministic pool near the top rotation score for variety while preserving strong rotation
        int scoreFloor = (int) Math.floor(topScore * 0.94);
        int poolEnd = 1;
        while (poolEnd < eligible.size() && poolEnd < TOP_POOL_SIZE
                && eligible.get(poolEnd).rotationScore() >= scoreFloor) {
            poolEnd++;
        }
        List<ValidCombo> pool = eligible.subList(0, poolEnd);

        long seed = puzzleDate.toEpochDay() * 0x9E3779B97F4A7C15L ^ 0x517CC1B727220A95L;
        Random rng = new Random(seed);
        ValidCombo chosen = pool.get(rng.nextInt(pool.size()));

        List<Integer> rowIndices = new ArrayList<>(List.of(chosen.club0(), chosen.club1(), chosen.club2()));
        List<Integer> colIndices = new ArrayList<>(List.of(chosen.col0(), chosen.col1(), chosen.col2()));
        Collections.shuffle(rowIndices, rng);
        Collections.shuffle(colIndices, rng);

        List<ClubInfo> chosenRows = rowIndices.stream().map(clubs::get).toList();
        List<ColumnSpec> chosenCols = colIndices.stream().map(columns::get).toList();
        List<Set<Integer>> cellAnswers = new ArrayList<>(9);
        for (int rIdx : rowIndices) {
            for (int cIdx : colIndices) {
                cellAnswers.add(Collections.unmodifiableSet(new LinkedHashSet<>(cellMap[rIdx][cIdx])));
            }
        }

        return Optional.of(new GeneratedGrid(
                chosenRows,
                chosenCols,
                chosen.signature(),
                List.copyOf(cellAnswers),
                chosen.minCellAnswers(),
                chosen.singleAnswerCells(),
                totalValidCombinations
        ));
    }

    private static List<ColumnSpec> buildCandidateColumns(List<Candidate> candidates,
                                                          Map<Integer, Integer> clubIndexById) {
        Map<String, Set<Integer>> countryClubs = new HashMap<>();
        for (Candidate c : candidates) {
            if (!clubIndexById.containsKey(c.clubId())) continue;
            String nat = GridCriteria.normalizeNationality(c.nationality());
            if (nat == null) continue;
            countryClubs.computeIfAbsent(nat, ignored -> new HashSet<>()).add(c.clubId());
        }

        List<ColumnSpec> result = new ArrayList<>(GridCriteria.allRegions());
        countryClubs.entrySet().stream()
                .filter(e -> e.getValue().size() >= 3)
                .map(Map.Entry::getKey)
                .sorted()
                .forEach(country -> result.add(GridCriteria.countryColumn(country)));
        return result;
    }
}
