package com.premierhub.minigame.grid;

import com.premierhub.minigame.grid.GridData.Candidate;
import com.premierhub.minigame.grid.GridData.ClubInfo;
import com.premierhub.minigame.grid.GridData.ColumnSpec;
import com.premierhub.minigame.grid.GridData.ColumnType;
import com.premierhub.minigame.grid.GridPuzzleGenerator.RecentPuzzle;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
    void generatesValidGridWithSingleAnswerCapAndDeterminism() {
        List<ClubInfo> clubs = List.of(
                new ClubInfo(1, "Arsenal FC", "ARS"),
                new ClubInfo(2, "Liverpool FC", "LIV"),
                new ClubInfo(3, "Manchester City FC", "MCI"),
                new ClubInfo(4, "Chelsea FC", "CHE")
        );
        List<Candidate> candidates = buildRichDataset(clubs);

        LocalDate date = LocalDate.of(2026, 12, 1);
        Optional<GridPuzzleGenerator.GeneratedGrid> first = GridPuzzleGenerator.generate(date, clubs, candidates, List.of());
        Optional<GridPuzzleGenerator.GeneratedGrid> second = GridPuzzleGenerator.generate(date, clubs, candidates, List.of());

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
        int singles = 0;
        for (int i = 0; i < 9; i++) {
            int sz = g.cellAnswers().get(i).size();
            assertTrue(sz >= 1, "Cell " + i + " must have >= 1 answer");
            if (sz == 1) singles++;
        }
        assertTrue(singles <= GridPuzzleGenerator.MAX_SINGLE_ANSWER_CELLS,
                "At most 2 cells may have exactly 1 answer, found " + singles);
        assertEquals(singles, g.singleAnswerCells());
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
    void allowsAtMostTwoSingleAnswerCellsAndRejectsThree() {
        List<ClubInfo> clubs = List.of(
                new ClubInfo(1, "Arsenal FC", "ARS"),
                new ClubInfo(2, "Liverpool FC", "LIV"),
                new ClubInfo(3, "Chelsea FC", "CHE")
        );
        // 3 cells with 1 answer (Spain has 1 player in each of the 3 clubs) -> INVALID!
        List<Candidate> candidates = new ArrayList<>();
        int pid = 1;
        for (ClubInfo c : clubs) {
            candidates.add(new Candidate(pid, "P" + pid++, c.id(), "England", 10, 80));
            candidates.add(new Candidate(pid, "P" + pid++, c.id(), "England", 11, 80));
            candidates.add(new Candidate(pid, "P" + pid++, c.id(), "France", 12, 80));
            candidates.add(new Candidate(pid, "P" + pid++, c.id(), "France", 13, 80));
            candidates.add(new Candidate(pid, "P" + pid++, c.id(), "Spain", 14, 80));
        }
        assertTrue(GridPuzzleGenerator.generate(LocalDate.of(2026, 12, 1), clubs, candidates, List.of()).isEmpty());

        // Add 1 more Spain player to club 1 -> now exactly 2 cells have 1 answer -> VALID!
        candidates.add(new Candidate(pid, "P" + pid++, 1, "Spain", 15, 80));
        var grid = GridPuzzleGenerator.generate(LocalDate.of(2026, 12, 1), clubs, candidates, List.of());
        assertTrue(grid.isPresent());
        assertEquals(2, grid.get().singleAnswerCells());
        assertEquals(1, grid.get().minCellAnswers());
    }

    @Test
    void doesNotReuseYesterdayClubsAndEnglandNeverAppearsBackToBack() {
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
                "England", "England",
                "France", "France",
                "Spain", "Spain",
                "Germany", "Germany"
        };
        for (ClubInfo c : clubs) {
            for (String nat : nats) {
                candidates.add(new Candidate(pid, "P" + pid++, c.id(), nat, 10, 80));
            }
        }

        // Yesterday used clubs {1, 2, 3} and included COUNTRY:England
        LocalDate day2 = LocalDate.of(2026, 12, 2);
        RecentPuzzle yesterday = new RecentPuzzle(
                day2.minusDays(1),
                List.of(1, 2, 3),
                List.of("COUNTRY:England", "COUNTRY:France", "COUNTRY:Spain"),
                "1,2,3|COUNTRY:England,COUNTRY:France,COUNTRY:Spain"
        );

        var grid = GridPuzzleGenerator.generate(day2, clubs, candidates, List.of(yesterday)).orElseThrow();
        for (ClubInfo c : grid.rows()) {
            assertFalse(Set.of(1, 2, 3).contains(c.id()), "Must not reuse yesterday club " + c.name());
        }
        assertTrue(grid.cols().stream().noneMatch(GridCriteria::isEngland),
                "England must not appear two days in a row");
    }

    @Test
    void rotatesColumnsAndClubsOverSixtyConsecutiveDays() {
        List<ClubInfo> clubs = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            clubs.add(new ClubInfo(i, "Club " + i + " FC", "C" + i));
        }
        String[] nats = {
                "England", "France", "Spain", "Germany", "Netherlands",
                "Portugal", "Belgium", "Italy", "Brazil", "Nigeria", "Norway"
        };
        List<Candidate> candidates = new ArrayList<>();
        int pid = 1;
        for (ClubInfo c : clubs) {
            for (String nat : nats) {
                candidates.add(new Candidate(pid, "P" + pid++, c.id(), nat, 10, 80));
                candidates.add(new Candidate(pid, "P" + pid++, c.id(), nat, 11, 78));
            }
        }

        List<RecentPuzzle> history = new ArrayList<>();
        Map<String, Integer> colCounts = new HashMap<>();
        Map<Integer, Integer> clubCounts = new HashMap<>();
        LocalDate start = LocalDate.of(2026, 12, 1);

        boolean prevHadEngland = false;
        Set<Integer> prevClubs = Set.of();
        for (int d = 0; d < 60; d++) {
            LocalDate date = start.plusDays(d);
            List<RecentPuzzle> window = history.stream()
                    .filter(rp -> !rp.puzzleDate().isBefore(date.minusDays(60)))
                    .toList();
            var grid = GridPuzzleGenerator.generate(date, clubs, candidates, window).orElseThrow();

            // Check no club repeat from yesterday & no back-to-back England
            Set<Integer> curClubs = grid.rows().stream().map(ClubInfo::id).collect(Collectors.toSet());
            for (Integer cid : curClubs) {
                assertFalse(prevClubs.contains(cid), "Day " + d + " reused yesterday club " + cid);
                clubCounts.merge(cid, 1, Integer::sum);
            }
            boolean curHasEngland = grid.cols().stream().anyMatch(GridCriteria::isEngland);
            assertFalse(prevHadEngland && curHasEngland, "England appeared 2 days in a row at day " + d);

            List<String> colKeys = grid.cols().stream().map(ColumnSpec::key).toList();
            for (String key : colKeys) {
                colCounts.merge(key, 1, Integer::sum);
            }

            history.add(new RecentPuzzle(date, List.copyOf(curClubs), colKeys, grid.comboSignature()));
            prevClubs = curClubs;
            prevHadEngland = curHasEngland;
        }

        // Every country column + 3 regions (14 candidate columns total) must appear at least once
        for (String nat : nats) {
            String key = "COUNTRY:" + nat;
            assertTrue(colCounts.getOrDefault(key, 0) >= 1, "Column " + key + " never appeared in 60 days");
        }
        for (ColumnSpec reg : GridCriteria.allRegions()) {
            assertTrue(colCounts.getOrDefault(reg.key(), 0) >= 1, "Region " + reg.key() + " never appeared in 60 days");
        }
        // No column may exceed 40% of days (24 / 60)
        for (var entry : colCounts.entrySet()) {
            assertTrue(entry.getValue() <= 24,
                    "Column " + entry.getKey() + " appeared " + entry.getValue() + "/60 times (>40%)");
        }
        // All 10 clubs must be used
        assertEquals(10, clubCounts.size());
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
        assertTrue(GridPuzzleGenerator.generate(LocalDate.of(2026, 12, 1), clubs, candidates, List.of()).isEmpty());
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
        assertTrue(GridPuzzleGenerator.generate(LocalDate.of(2026, 12, 1), clubs, candidates, List.of()).isEmpty());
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
