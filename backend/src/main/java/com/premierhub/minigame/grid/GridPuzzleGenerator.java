package com.premierhub.minigame.grid;

import com.premierhub.minigame.grid.GridData.Candidate;
import com.premierhub.minigame.grid.GridData.ClubInfo;
import com.premierhub.minigame.grid.GridData.ColumnSpec;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

public final class GridPuzzleGenerator {
    public static final int MIN_ANSWERS_PER_CELL = 2;
    private static final int MIN_VARIETY_POOL = 60;

    public record GeneratedGrid(List<ClubInfo> rows, List<ColumnSpec> cols,
                                String comboSignature, List<Set<Integer>> cellAnswers,
                                int minCellAnswers, int totalValidCombinations) { }

    private record ValidCombo(int club0, int club1, int club2,
                              int col0, int col1, int col2,
                              String signature, int minCellAnswers) { }

    private GridPuzzleGenerator() { }

    public static Optional<GeneratedGrid> generate(LocalDate puzzleDate,
                                                   List<ClubInfo> allClubs,
                                                   List<Candidate> candidates,
                                                   Set<String> recentSignatures) {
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

        // Collect all candidate columns: 3 regions + every country appearing in >= 3 clubs with >= 2 players each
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

        // Enumerate all valid (3 clubs, 3 columns) combinations
        List<ValidCombo> allValid = new ArrayList<>();
        List<ValidCombo> nonRecentValid = new ArrayList<>();
        int maxMinCell = 0;

        for (int c0 = 0; c0 < numCols; c0++) {
            ColumnSpec col0 = columns.get(c0);
            for (int c1 = c0 + 1; c1 < numCols; c1++) {
                ColumnSpec col1 = columns.get(c1);
                if (GridCriteria.conflicts(col0, col1)) continue;
                for (int c2 = c1 + 1; c2 < numCols; c2++) {
                    ColumnSpec col2 = columns.get(c2);
                    if (GridCriteria.conflicts(col0, col2) || GridCriteria.conflicts(col1, col2)) continue;
                    int engCount = (GridCriteria.isEngland(col0) ? 1 : 0)
                            + (GridCriteria.isEngland(col1) ? 1 : 0)
                            + (GridCriteria.isEngland(col2) ? 1 : 0);
                    if (engCount > 1) continue;

                    // Qualifying clubs for this column triple
                    int[] qual = new int[numClubs];
                    int qualLen = 0;
                    for (int r = 0; r < numClubs; r++) {
                        if (cellMap[r][c0].size() >= MIN_ANSWERS_PER_CELL
                                && cellMap[r][c1].size() >= MIN_ANSWERS_PER_CELL
                                && cellMap[r][c2].size() >= MIN_ANSWERS_PER_CELL) {
                            qual[qualLen++] = r;
                        }
                    }
                    if (qualLen < 3) continue;

                    List<ColumnSpec> colList = List.of(col0, col1, col2);
                    for (int i = 0; i < qualLen; i++) {
                        int r0 = qual[i];
                        int min0 = Math.min(cellMap[r0][c0].size(), Math.min(cellMap[r0][c1].size(), cellMap[r0][c2].size()));
                        for (int j = i + 1; j < qualLen; j++) {
                            int r1 = qual[j];
                            int min01 = Math.min(min0, Math.min(cellMap[r1][c0].size(), Math.min(cellMap[r1][c1].size(), cellMap[r1][c2].size())));
                            for (int k = j + 1; k < qualLen; k++) {
                                int r2 = qual[k];
                                int minCell = Math.min(min01, Math.min(cellMap[r2][c0].size(), Math.min(cellMap[r2][c1].size(), cellMap[r2][c2].size())));
                                String sig = GridCriteria.comboSignature(
                                        List.of(clubs.get(r0).id(), clubs.get(r1).id(), clubs.get(r2).id()),
                                        colList);
                                ValidCombo combo = new ValidCombo(r0, r1, r2, c0, c1, c2, sig, minCell);
                                allValid.add(combo);
                                if (!recentSignatures.contains(sig)) {
                                    nonRecentValid.add(combo);
                                    if (minCell > maxMinCell) {
                                        maxMinCell = minCell;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (nonRecentValid.isEmpty()) {
            return Optional.empty();
        }

        // Prioritize combos with the largest minCellAnswers; expand downward only if the top tier is small (< 60)
        List<ValidCombo> pool = new ArrayList<>();
        for (int threshold = maxMinCell; threshold >= MIN_ANSWERS_PER_CELL; threshold--) {
            final int t = threshold;
            pool = nonRecentValid.stream().filter(c -> c.minCellAnswers() >= t).toList();
            if (pool.size() >= MIN_VARIETY_POOL || threshold == MIN_ANSWERS_PER_CELL) {
                break;
            }
        }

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
                allValid.size()
        ));
    }

    private static List<ColumnSpec> buildCandidateColumns(List<Candidate> candidates,
                                                          Map<Integer, Integer> clubIndexById) {
        Map<String, Map<Integer, Integer>> countryClubCounts = new HashMap<>();
        for (Candidate c : candidates) {
            if (!clubIndexById.containsKey(c.clubId())) continue;
            String nat = GridCriteria.normalizeNationality(c.nationality());
            if (nat == null) continue;
            countryClubCounts.computeIfAbsent(nat, ignored -> new HashMap<>())
                    .merge(c.clubId(), 1, Integer::sum);
        }

        List<ColumnSpec> result = new ArrayList<>(GridCriteria.allRegions());
        countryClubCounts.entrySet().stream()
                .filter(e -> e.getValue().values().stream().filter(cnt -> cnt >= MIN_ANSWERS_PER_CELL).count() >= 3)
                .map(Map.Entry::getKey)
                .sorted()
                .forEach(country -> result.add(GridCriteria.countryColumn(country)));
        return result;
    }
}
