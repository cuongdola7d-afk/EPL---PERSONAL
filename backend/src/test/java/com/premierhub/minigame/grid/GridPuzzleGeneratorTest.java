package com.premierhub.minigame.grid;

import com.premierhub.minigame.grid.GridData.Candidate;
import com.premierhub.minigame.grid.GridData.ClubInfo;
import com.premierhub.minigame.grid.GridData.ColumnSpec;
import com.premierhub.minigame.grid.GridData.ColumnType;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GridPuzzleGeneratorTest {

    @Test
    void normalizesIvoryCoastAndMatchesRegions() {
        assertEquals("Ivory Coast", GridCriteria.normalizeNationality("Côte d'Ivoire"));
        assertEquals("Ivory Coast", GridCriteria.normalizeNationality("Cote d'Ivoire"));
        assertEquals("England", GridCriteria.normalizeNationality("  England  "));

        ColumnSpec africa = GridCriteria.fromStored(ColumnType.REGION, GridCriteria.REGION_AFRICA);
        ColumnSpec ivoryCoast = GridCriteria.countryColumn("Ivory Coast");
        ColumnSpec southAmerica = GridCriteria.fromStored(ColumnType.REGION, GridCriteria.REGION_SOUTH_AMERICA);
        ColumnSpec brazil = GridCriteria.countryColumn("Brazil");
        ColumnSpec nordic = GridCriteria.fromStored(ColumnType.REGION, GridCriteria.REGION_NORDIC);
        ColumnSpec norway = GridCriteria.countryColumn("Norway");
        ColumnSpec france = GridCriteria.countryColumn("France");

        assertTrue(GridCriteria.matches(africa, "Côte d'Ivoire"));
        assertTrue(GridCriteria.matches(ivoryCoast, "Côte d'Ivoire"));
        assertTrue(GridCriteria.matches(southAmerica, "Brazil"));
        assertTrue(GridCriteria.matches(nordic, "Norway"));
        assertFalse(GridCriteria.matches(africa, "France"));

        // Country inside a region must conflict with that region
        assertTrue(GridCriteria.conflicts(africa, ivoryCoast));
        assertTrue(GridCriteria.conflicts(ivoryCoast, africa));
        assertTrue(GridCriteria.conflicts(southAmerica, brazil));
        assertTrue(GridCriteria.conflicts(nordic, norway));

        // Disjoint columns do not conflict
        assertFalse(GridCriteria.conflicts(africa, brazil));
        assertFalse(GridCriteria.conflicts(southAmerica, nordic));
        assertFalse(GridCriteria.conflicts(france, africa));
        assertFalse(GridCriteria.conflicts(france, brazil));
    }

    @Test
    void generatesValidGridWithAllConstraintsSatisfiedAndDeterministic() {
        List<ClubInfo> clubs = List.of(
                new ClubInfo(1, "Arsenal FC", "ARS"),
                new ClubInfo(2, "Liverpool FC", "LIV"),
                new ClubInfo(3, "Manchester City FC", "MCI"),
                new ClubInfo(4, "Chelsea FC", "CHE")
        );
        List<Candidate> candidates = buildRichDataset(clubs);

        LocalDate date = LocalDate.of(2026, 12, 1);
        Optional<GridPuzzleGenerator.GeneratedGrid> first = GridPuzzleGenerator.generate(date, clubs, candidates, Set.of());
        Optional<GridPuzzleGenerator.GeneratedGrid> second = GridPuzzleGenerator.generate(date, clubs, candidates, Set.of());

        assertTrue(first.isPresent());
        assertTrue(second.isPresent());
        GridPuzzleGenerator.GeneratedGrid g = first.get();

        // Deterministic for same date
        assertEquals(g.comboSignature(), second.get().comboSignature());
        assertEquals(g.rows(), second.get().rows());
        assertEquals(g.cols(), second.get().cols());
        assertEquals(g.cellAnswers(), second.get().cellAnswers());

        // 3 rows, 3 cols, 9 cells, each >= 2 answers
        assertEquals(3, g.rows().size());
        assertEquals(3, g.cols().size());
        assertEquals(9, g.cellAnswers().size());
        for (int i = 0; i < 9; i++) {
            assertTrue(g.cellAnswers().get(i).size() >= 2, "Cell " + i + " must have >= 2 answers");
        }
        assertTrue(g.totalValidCombinations() > 0);

        // Max 1 England column
        long englandCols = g.cols().stream().filter(GridCriteria::isEngland).count();
        assertTrue(englandCols <= 1);

        // No conflicting columns
        for (int a = 0; a < 3; a++) {
            for (int b = a + 1; b < 3; b++) {
                assertFalse(GridCriteria.conflicts(g.cols().get(a), g.cols().get(b)),
                        "Columns " + g.cols().get(a) + " and " + g.cols().get(b) + " must not conflict");
            }
        }

        // Every candidate matches at most 1 cell
        for (Candidate candidate : candidates) {
            int matchCount = 0;
            for (Set<Integer> answers : g.cellAnswers()) {
                if (answers.contains(candidate.playerId())) {
                    matchCount++;
                }
            }
            assertTrue(matchCount <= 1, "Candidate " + candidate.playerId() + " matched " + matchCount + " cells");
        }
    }

    @Test
    void respectsRecentSignaturesAndAvoidsRepeatsWithin60Days() {
        List<ClubInfo> clubs = List.of(
                new ClubInfo(1, "Arsenal FC", "ARS"),
                new ClubInfo(2, "Liverpool FC", "LIV"),
                new ClubInfo(3, "Manchester City FC", "MCI"),
                new ClubInfo(4, "Chelsea FC", "CHE")
        );
        List<Candidate> candidates = buildRichDataset(clubs);

        LocalDate date = LocalDate.of(2026, 12, 1);
        var g1 = GridPuzzleGenerator.generate(date, clubs, candidates, Set.of()).orElseThrow();
        var g2 = GridPuzzleGenerator.generate(date, clubs, candidates, Set.of(g1.comboSignature())).orElseThrow();

        assertNotEquals(g1.comboSignature(), g2.comboSignature());
    }

    @Test
    void returnsEmptyWhenInsufficientData() {
        List<ClubInfo> clubs = List.of(
                new ClubInfo(1, "Arsenal FC", "ARS"),
                new ClubInfo(2, "Liverpool FC", "LIV")
        );
        List<Candidate> candidates = List.of(
                new Candidate(1, "P1", 1, "England", 10, 80),
                new Candidate(2, "P2", 2, "England", 10, 80)
        );
        assertTrue(GridPuzzleGenerator.generate(LocalDate.of(2026, 12, 1), clubs, candidates, Set.of()).isEmpty());

        // 3 clubs but only 1 player per cell -> still invalid (< 2 answers per cell)
        List<ClubInfo> threeClubs = List.of(
                new ClubInfo(1, "Arsenal FC", "ARS"),
                new ClubInfo(2, "Liverpool FC", "LIV"),
                new ClubInfo(3, "Chelsea FC", "CHE")
        );
        List<Candidate> sparse = new ArrayList<>();
        int pid = 1;
        for (ClubInfo c : threeClubs) {
            sparse.add(new Candidate(pid, "P" + pid++, c.id(), "England", 10, 80));
            sparse.add(new Candidate(pid, "P" + pid++, c.id(), "France", 10, 80));
            sparse.add(new Candidate(pid, "P" + pid++, c.id(), "Brazil", 10, 80));
        }
        assertTrue(GridPuzzleGenerator.generate(LocalDate.of(2026, 12, 1), threeClubs, sparse, Set.of()).isEmpty());
    }

    @Test
    void neverCombinesCountryWithContainingRegionEvenWhenOnlyOption() {
        List<ClubInfo> clubs = List.of(
                new ClubInfo(1, "Arsenal FC", "ARS"),
                new ClubInfo(2, "Liverpool FC", "LIV"),
                new ClubInfo(3, "Chelsea FC", "CHE")
        );
        List<Candidate> candidates = new ArrayList<>();
        int pid = 1;
        for (ClubInfo c : clubs) {
            candidates.add(new Candidate(pid, "P" + pid++, c.id(), "Brazil", 10, 80));
            candidates.add(new Candidate(pid, "P" + pid++, c.id(), "Brazil", 11, 78));
            candidates.add(new Candidate(pid, "P" + pid++, c.id(), "England", 12, 80));
            candidates.add(new Candidate(pid, "P" + pid++, c.id(), "England", 13, 78));
        }
        // Only {Brazil, SOUTH_AMERICA, England} would have 3 columns, but Brazil conflicts with SOUTH_AMERICA -> empty!
        assertTrue(GridPuzzleGenerator.generate(LocalDate.of(2026, 12, 1), clubs, candidates, Set.of()).isEmpty());
    }

    private static List<Candidate> buildRichDataset(List<ClubInfo> clubs) {
        List<Candidate> list = new ArrayList<>();
        int pid = 100;
        String[] nationalities = {
                "England", "England", "England",
                "France", "France",
                "Brazil", "Brazil",
                "Côte d'Ivoire", "Nigeria",
                "Norway", "Sweden"
        };
        for (ClubInfo club : clubs) {
            for (String nat : nationalities) {
                list.add(new Candidate(pid, "Player " + pid, club.id(), nat, (pid % 30) + 1, 75 + (pid % 15)));
                pid++;
            }
        }
        Set<Integer> ids = new HashSet<>();
        for (Candidate c : list) {
            assertTrue(ids.add(c.playerId()));
        }
        return list;
    }
}
