package com.premierhub.fpl;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FplMappingReaderTest {

    private final FplMappingReader reader = new FplMappingReader();

    @Test
    void readsEntireRepoPlayerMapWithoutMissingColumnsOrInvalidRows() throws Exception {
        Path repoPlayerMap = resolveRepoDataFile("fpl-2026/player-map.csv");
        Map<Integer, FplMappingReader.PlayerMapping> players = reader.readPlayers(repoPlayerMap);

        assertFalse(players.isEmpty(), "player-map.csv must contain player mappings");
        long dataLineCount = Files.readAllLines(repoPlayerMap).stream()
                .skip(1)
                .filter(line -> !line.isBlank())
                .count();
        assertEquals(dataLineCount, players.size(), "Every non-blank data row in player-map.csv must be parsed");

        for (FplMappingReader.PlayerMapping mapping : players.values()) {
            assertTrue(mapping.fplElementId() > 0);
            assertTrue(mapping.playerId() > 0);
            assertFalse(mapping.fplName().isBlank());
            assertFalse(mapping.playerName().isBlank());
            assertFalse(mapping.source().isBlank());
            assertNotNull(mapping.verifiedOn());
        }
    }

    @Test
    void readsBundledMappingsFromClasspathAndMatchesRepoFiles() throws Exception {
        FplMappingReader.BundledMappings bundled = reader.readBundledMappings();

        assertEquals(20, bundled.teams().size(), "team-map.csv must contain 20 Premier League clubs");
        assertFalse(bundled.players().isEmpty(), "Bundled player-map.csv must not be empty");
        assertEquals("classpath:" + FplMappingReader.CLASSPATH_TEAM_MAP, bundled.teamsSource());
        assertEquals("classpath:" + FplMappingReader.CLASSPATH_PLAYER_MAP, bundled.playersSource());

        Path repoPlayerMap = resolveRepoDataFile("fpl-2026/player-map.csv");
        assertEquals(reader.readPlayers(repoPlayerMap).size(), bundled.players().size());
    }

    @Test
    void rejectsPlayerMapRowWithMissingColumns() {
        String malformed = """
                fpl_element_id,player_id,fpl_name,player_name,source,verified_on
                1,2000001001,David Raya,David Raya,roster-2026-09-30,2026-11-21
                678,2000030270,Luke Chambers,Luke Chambers
                """;

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> reader.readPlayers(new BufferedReader(new StringReader(malformed)))
        );
        assertTrue(ex.getMessage().contains("line 3"));
        assertTrue(ex.getMessage().contains("Expected 6 columns"));
    }

    @Test
    void rejectsPlayerMapRowWithBlankRequiredColumn() {
        String missingField = """
                fpl_element_id,player_id,fpl_name,player_name,source,verified_on
                678,2000030270,Luke Chambers,Luke Chambers,,2026-12-08
                """;

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> reader.readPlayers(new BufferedReader(new StringReader(missingField)))
        );
        assertTrue(ex.getMessage().contains("line 2"));
        assertTrue(ex.getMessage().contains("source"));
    }

    private static Path resolveRepoDataFile(String relativePath) {
        Path fromBackend = Path.of("data", relativePath);
        if (Files.exists(fromBackend)) {
            return fromBackend;
        }
        Path fromRepoRoot = Path.of("backend", "data", relativePath);
        if (Files.exists(fromRepoRoot)) {
            return fromRepoRoot;
        }
        throw new IllegalStateException("Could not find repo data file: " + relativePath);
    }
}
