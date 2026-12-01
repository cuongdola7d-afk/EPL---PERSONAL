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
import java.util.stream.Collectors;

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

        assertTrue(GridCriteria.conflicts(africa, ivoryCoast));
        assertTrue(GridCriteria.conflicts(ivoryCoast, africa));
        assertTrue(GridCriteria.conflicts(southAmerica, brazil));
        assertTrue(GridCriteria.conflicts(nordic, norway));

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

        assertEquals(g.comboSignature(), second.get().comboSignature());
        assertEquals(g.rows(), second.get().rows());
        assertEquals(g.cols(), second.get().cols());
        assertEquals(g.cellAnswers(), second.get().cellAnswers());

        assertEquals(3, g.rows().size());
        assertEquals(3, g.cols().size());
        assertEquals(9, g.cellAnswers().size());
        int twoCount = 0;
        for (int i = 0; i < 9; i++) {
            int sz = g.cellAnswers().get(i).size();
            assertTrue(sz >= 2, "Cell " + i + " must have >= 2 answers");
            if (sz == 2) twoCount++;
        }
        assertTrue(twoCount <= GridPuzzleGenerator.MAX_TWO_ANSWER_CELLS,
                "At most 3 cells may have exactly 2 answers, found " + twoCount);
        assertEquals(twoCount, g.twoAnswerCells());
        assertTrue(g.totalValidCombinations() > 0);

        long englandCols = g.cols().stream().filter(GridCriteria::isEngland).count();
        assertTrue(englandCols <= 1);

        for (int a = 0; a < 3; a++) {
            for (int b = a + 1; b < 3; b++) {
                assertFalse(GridCriteria.conflicts(g.cols().get(a), g.cols().get(b)));
            }
        }

        for (Candidate candidate : candidates) {
            int matchCount = 0;
            for (Set<Integer> answers : g.cellAnswers()) {
                if (answers.contains(candidate.playerId())) matchCount++;
            }
            assertTrue(matchCount <= 1);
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
    void doesNotReuseYesterdayClubsOrColumns() {
        List<ClubInfo> clubs = List.of(
                new ClubInfo(1, "Arsenal FC", "ARS"),
                new ClubInfo(2, "Liverpool FC", "LIV"),
                new ClubInfo(3, "Manchester City FC", "MCI"),
                new ClubInfo(4, "Chelsea FC", "CHE"),
                new ClubInfo(5, "Tottenham Hotspur FC", "TOT"),
                new ClubInfo(6, "Newcastle United FC", "NEW")
        );
        List<Candidate> candidates = new ArrayList<>();
        int pid = 1;
        String[] nats = {
                "England", "England", "England",
                "France", "France", "France",
                "Spain", "Spain", "Spain",
                "Netherlands", "Netherlands", "Netherlands",
                "Germany", "Germany", "Germany",
                "Portugal", "Portugal", "Portugal"
        };
        for (ClubInfo c : clubs) {
            for (String nat : nats) {
                candidates.add(new Candidate(pid, "P" + pid, c.id(), nat, 10, 80));
                pid++;
            }
        }

        var day1 = GridPuzzleGenerator.generate(LocalDate.of(2026, 12, 1), clubs, candidates, Set.of()).orElseThrow();
        Set<Integer> prevClubs = day1.rows().stream().map(ClubInfo::id).collect(Collectors.toSet());
        Set<String> prevCols = day1.cols().stream().map(ColumnSpec::key).collect(Collectors.toSet());

        var day2 = GridPuzzleGenerator.generate(
                LocalDate.of(2026, 12, 2), clubs, candidates, Set.of(day1.comboSignature()), prevClubs, prevCols)
                .orElseThrow();

        for (ClubInfo c : day2.rows()) {
            assertFalse(prevClubs.contains(c.id()), "Day 2 must not reuse club " + c.name());
        }
        for (ColumnSpec col : day2.cols()) {
            assertFalse(prevCols.contains(col.key()), "Day 2 must not reuse column " + col.key());
        }
    }

    @Test
    void rejectsGridWithMoreThanThreeTwoAnswerCells() {
        List<ClubInfo> clubs = List.of(
                new ClubInfo(1, "Arsenal FC", "ARS"),
                new ClubInfo(2, "Liverpool FC", "LIV"),
                new ClubInfo(3, "Chelsea FC", "CHE")
        );
        // Every cell has exactly 2 answers -> 9 cells with 2 answers (> 3) -> invalid!
        List<Candidate> candidates = new ArrayList<>();
        int pid = 1;
        for (ClubInfo c : clubs) {
            for (String nat : List.of("England", "England", "France", "France", "Spain", "Spain")) {
                candidates.add(new Candidate(pid, "P" + pid, c.id(), nat, 10, 80));
                pid++;
            }
        }
        assertTrue(GridPuzzleGenerator.generate(LocalDate.of(2026, 12, 1), clubs, candidates, Set.of()).isEmpty());

        // Now boost 6 of the 9 cells to 3 answers (leaving exactly 3 cells with 2 answers) -> valid!
        for (ClubInfo c : clubs) {
            candidates.add(new Candidate(pid, "P" + pid, c.id(), "England", 11, 80));
            pid++;
            candidates.add(new Candidate(pid, "P" + pid, c.id(), "France", 12, 80));
            pid++;
        }
        var grid = GridPuzzleGenerator.generate(LocalDate.of(2026, 12, 1), clubs, candidates, Set.of());
        assertTrue(grid.isPresent());
        assertEquals(3, grid.get().twoAnswerCells());
    }

    @Test
    void prioritizesGridWithHigherTotalAnswers() {
        List<ClubInfo> clubs = List.of(
                new ClubInfo(1, "Arsenal FC", "ARS"),
                new ClubInfo(2, "Liverpool FC", "LIV"),
                new ClubInfo(3, "Chelsea FC", "CHE")
        );
        // 4 countries -> 2 disjoint choices for the 3rd column: Spain (3 each) vs Germany (8 each).
        // Combos with Germany have totalAnswers = 3*3 + 3*3 + 3*8 = 42, while Spain has 27.
        List<Candidate> candidates = new ArrayList<>();
        int pid = 1;
        for (ClubInfo c : clubs) {
            for (int i = 0; i < 3; i++) candidates.add(new Candidate(pid, "P" + pid++, c.id(), "England", 10, 80));
            for (int i = 0; i < 3; i++) candidates.add(new Candidate(pid, "P" + pid++, c.id(), "France", 10, 80));
            for (int i = 0; i < 3; i++) candidates.add(new Candidate(pid, "P" + pid++, c.id(), "Spain", 10, 80));
            for (int i = 0; i < 8; i++) candidates.add(new Candidate(pid, "P" + pid++, c.id(), "Germany", 10, 80));
        }

        var grid = GridPuzzleGenerator.generate(LocalDate.of(2026, 12, 1), clubs, candidates, Set.of()).orElseThrow();
        boolean hasGermany = grid.cols().stream().anyMatch(c -> c.code().equals("Germany"));
        assertTrue(hasGermany, "Generator should prioritize higher totalAnswers grid containing Germany");
        assertEquals(42, grid.totalAnswers());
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
            for (int i = 0; i < 3; i++) candidates.add(new Candidate(pid, "P" + pid++, c.id(), "Brazil", 10, 80));
            for (int i = 0; i < 3; i++) candidates.add(new Candidate(pid, "P" + pid++, c.id(), "England", 12, 80));
        }
        assertTrue(GridPuzzleGenerator.generate(LocalDate.of(2026, 12, 1), clubs, candidates, Set.of()).isEmpty());
    }

    private static List<Candidate> buildRichDataset(List<ClubInfo> clubs) {
        List<Candidate> list = new ArrayList<>();
        int pid = 100;
        String[] nationalities = {
                "England", "England", "England", "England",
                "France", "France", "France",
                "Brazil", "Brazil", "Brazil",
                "Côte d'Ivoire", "Nigeria", "Senegal",
                "Norway", "Sweden", "Denmark"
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
