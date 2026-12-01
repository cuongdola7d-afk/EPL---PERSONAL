package com.premierhub.minigame.grid;

import com.premierhub.minigame.grid.GridData.PlayStatus;
import com.premierhub.minigame.grid.GridData.Puzzle;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:grid-it;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema.sql,classpath:auth-schema.sql,classpath:fantasy-gameweek-schema.sql,classpath:fantasy-entry-schema.sql,classpath:fantasy-result-schema.sql,classpath:grid-schema.sql",
        "premierhub.grid.enabled=true",
        "premierhub.wordle.enabled=false",
        "premierhub.minigame.enabled=false",
        "premierhub.auth-proxy.enabled=false",
        "PREMIERHUB_GOOGLE_CLIENT_ID=",
        "PREMIERHUB_GOOGLE_CLIENT_SECRET=",
        "PREMIERHUB_CORS_ALLOWED_ORIGINS=https://prismaxi.vercel.app",
        "logging.level.root=WARN",
        "debug=false"
})
@AutoConfigureMockMvc
class GridIntegrationTest {
    private static final String API = "/api/minigame/grid";
    private static final Instant DAY1_NOON_VN = Instant.parse("2026-12-01T05:00:00Z");   // 12:00 VN (01/12)
    private static final Instant DAY1_2359_VN = Instant.parse("2026-12-01T16:59:59Z");   // 23:59:59 VN (01/12)
    private static final Instant DAY2_0000_VN = Instant.parse("2026-12-01T17:00:00Z");   // 00:00:00 VN (02/12)

    @Autowired JdbcTemplate jdbc;
    @Autowired GridService service;
    @Autowired GridRepository repository;
    @Autowired MockMvc mvc;
    @MockitoBean(name = "gridClock") Clock clock;

    private final AtomicReference<Instant> time = new AtomicReference<>();
    private final JsonMapper json = JsonMapper.builder().build();

    private int outsideClubPlayerId;
    private int mismatchNationalityPlayerId;

    @BeforeEach
    void setUp() {
        service.evictCaches();
        for (String table : List.of(
                "grid_play_cells", "grid_plays", "grid_puzzles",
                "player_eligible_positions", "player_specific_positions", "manual_player_memberships",
                "player_season_profiles", "player_season_stats", "season_clubs", "players", "clubs", "accounts", "seasons")) {
            jdbc.update("DELETE FROM " + table);
        }
        time.set(DAY1_NOON_VN);
        when(clock.instant()).thenAnswer(inv -> time.get());

        jdbc.update("INSERT INTO accounts VALUES (101,'a@example.test','Player A',NULL,'USER',CURRENT_TIMESTAMP),"
                + "(102,'b@example.test','Player B',NULL,'USER',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO seasons VALUES (39, 2026)");
        jdbc.update("INSERT INTO clubs VALUES "
                + "(1,'Arsenal FC','London'),"
                + "(2,'Liverpool FC','Liverpool'),"
                + "(3,'Manchester City FC','Manchester'),"
                + "(4,'Chelsea FC','London'),"
                + "(5,'Tottenham Hotspur FC','London'),"
                + "(6,'Newcastle United FC','Newcastle'),"
                + "(7,'Fulham FC','London')");
        jdbc.update("INSERT INTO season_clubs VALUES (39,2026,1),(39,2026,2),(39,2026,3),(39,2026,4),(39,2026,5),(39,2026,6),(39,2026,7)");

        // Populate clubs 1..6 with 6 nationalities x 3 players each so day 1 and day 2 have disjoint clubs & columns
        // Club 7 gets only 1 player so Club 7 can never be selected as a row -> great for NOT_IN_CLUBS test!
        int pid = 1000;
        for (int clubId : List.of(1, 2, 3, 4, 5, 6)) {
            for (String nat : List.of("England", "France", "Spain", "Netherlands", "Germany", "Portugal")) {
                addPlayer(pid++, nat + " One C" + clubId, clubId, nat, 84);
                addPlayer(pid++, nat + " Two C" + clubId, clubId, nat, 76);
                addPlayer(pid++, nat + " Three C" + clubId, clubId, nat, 72);
            }
        }
        // Player in Club 7 (never in row clubs 1..6)
        outsideClubPlayerId = pid++;
        addPlayer(outsideClubPlayerId, "Outside Club Player", 7, "England", 82);

        // Japan players in clubs 1..6 (never match any column)
        mismatchNationalityPlayerId = pid;
        for (int clubId : List.of(1, 2, 3, 4, 5, 6)) {
            addPlayer(pid++, "Japan Player C" + clubId, clubId, "Japan", 80);
        }
    }

    private void addPlayer(int id, String name, int clubId, String nationality, int ovr) {
        jdbc.update("INSERT INTO players VALUES (?, ?)", id, name);
        jdbc.update("INSERT INTO player_season_stats (league_id,season_year,player_id,club_id,position) VALUES (39,2026,?,?,'MIDFIELDER')", id, clubId);
        jdbc.update("INSERT INTO manual_player_memberships VALUES (39,2026,?,?,'2026-07-01',NULL)", id, clubId);
        jdbc.update("INSERT INTO player_season_profiles (league_id,season_year,player_id,club_id,nationality,birth_date,shirt_number,fc27_overall) VALUES (39,2026,?,?,?,'1998-01-01',10,?)",
                id, clubId, nationality, ovr);
        jdbc.update("INSERT INTO player_specific_positions VALUES (39,2026,?,'CM')", id);
    }

    @Test
    void infoIsPublicDoesNotCreatePuzzleAndAuthEndpointsRequireLogin() throws Exception {
        // 1. Public /info before any puzzle exists
        mvc.perform(get(API + "/info"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("max-age=30")))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.puzzleNumber").value(nullValue()))
                .andExpect(jsonPath("$.date").value("2026-12-01"))
                .andExpect(jsonPath("$.nextAt").isNotEmpty());

        // Confirm /info did NOT lazily create a puzzle
        Integer puzzleCount = jdbc.queryForObject("SELECT COUNT(*) FROM grid_puzzles", Integer.class);
        assertEquals(0, puzzleCount);

        // 2. Auth endpoints require login
        mvc.perform(get(API + "/today"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        mvc.perform(get(API + "/stats"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(API + "/today/guesses")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"playerId\":1000}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(API + "/today/give-up").with(csrf()))
                .andExpect(status().isUnauthorized());

        // 3. Mismatched X-PrismaXI-Account-ID returns 409 SESSION_CHANGED
        mvc.perform(get(API + "/today")
                        .with(user("a@example.test").roles("USER"))
                        .header("X-PrismaXI-Account-ID", "102"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SESSION_CHANGED"));
    }

    @Test
    void fullGameplayFlowCoversAllGuessReasonsNoLeakAndCompletion() throws Exception {
        // Start today's puzzle for Player A (account 101)
        String inProgressJson = mvc.perform(get(API + "/today")
                        .with(user("a@example.test").roles("USER"))
                        .header("X-PrismaXI-Account-ID", "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.puzzleNumber").value(1))
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.guessCount").value(0))
                .andExpect(jsonPath("$.wrongCount").value(0))
                .andExpect(jsonPath("$.rows.length()").value(3))
                .andExpect(jsonPath("$.cols.length()").value(3))
                .andExpect(jsonPath("$.filledCells.length()").value(0))
                .andExpect(jsonPath("$.cellSummaries").value(nullValue()))
                .andExpect(jsonPath("$.rarityScore").value(nullValue()))
                .andExpect(jsonPath("$.rarestPick").value(nullValue()))
                .andReturn().getResponse().getContentAsString();
        assertFalse(inProgressJson.contains("answerCount"), "Must not leak answerCount while IN_PROGRESS");
        assertFalse(inProgressJson.contains("singleAnswerCells"), "Must not leak singleAnswerCells while IN_PROGRESS");

        // /info now reflects puzzleNumber = 1
        mvc.perform(get(API + "/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.puzzleNumber").value(1));

        Puzzle puzzle = repository.findPuzzleByDate(LocalDate.of(2026, 12, 1)).orElseThrow();

        // 1. NOT_IN_CLUBS -> wrongCount = 1, guessCount = 1
        mvc.perform(post(API + "/today/guesses")
                        .with(user("a@example.test").roles("USER"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"playerId\":" + outsideClubPlayerId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.correct").value(false))
                .andExpect(jsonPath("$.reason").value("NOT_IN_CLUBS"))
                .andExpect(jsonPath("$.today.guessCount").value(1))
                .andExpect(jsonPath("$.today.wrongCount").value(1));

        // 2. NATIONALITY_MISMATCH (Japan player in puzzle's first row club) -> wrongCount = 2, guessCount = 2
        int row0ClubId = puzzle.rows().get(0).id();
        int japanInRow0 = mismatchNationalityPlayerId + (row0ClubId - 1);
        mvc.perform(post(API + "/today/guesses")
                        .with(user("a@example.test").roles("USER"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"playerId\":" + japanInRow0 + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.correct").value(false))
                .andExpect(jsonPath("$.reason").value("NATIONALITY_MISMATCH"))
                .andExpect(jsonPath("$.today.guessCount").value(2))
                .andExpect(jsonPath("$.today.wrongCount").value(2));

        // Pick two valid answers for cell 0
        List<Integer> cell0Answers = new ArrayList<>(puzzle.cellAnswers().get(0));
        assertTrue(cell0Answers.size() >= 2);
        int cell0First = cell0Answers.get(0);
        int cell0Second = cell0Answers.get(1);

        // 3. Correct guess for cell 0 -> guessCount = 3, wrongCount = 2, rarityPct = 100
        mvc.perform(post(API + "/today/guesses")
                        .with(user("a@example.test").roles("USER"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"playerId\":" + cell0First + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.correct").value(true))
                .andExpect(jsonPath("$.cellIndex").value(0))
                .andExpect(jsonPath("$.rarityPct").value(100))
                .andExpect(jsonPath("$.today.guessCount").value(3))
                .andExpect(jsonPath("$.today.wrongCount").value(2))
                .andExpect(jsonPath("$.today.cellSummaries").value(nullValue()));

        // 4. ALREADY_USED -> does NOT increment wrongCount or guessCount
        mvc.perform(post(API + "/today/guesses")
                        .with(user("a@example.test").roles("USER"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"playerId\":" + cell0First + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.correct").value(false))
                .andExpect(jsonPath("$.reason").value("ALREADY_USED"))
                .andExpect(jsonPath("$.today.guessCount").value(3))
                .andExpect(jsonPath("$.today.wrongCount").value(2));

        // 5. CELL_TAKEN (another valid player for cell 0) -> increments wrongCount (3) & guessCount (4)
        mvc.perform(post(API + "/today/guesses")
                        .with(user("a@example.test").roles("USER"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"playerId\":" + cell0Second + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.correct").value(false))
                .andExpect(jsonPath("$.reason").value("CELL_TAKEN"))
                .andExpect(jsonPath("$.cellIndex").value(0))
                .andExpect(jsonPath("$.today.guessCount").value(4))
                .andExpect(jsonPath("$.today.wrongCount").value(3));

        // 6. Fill remaining 8 cells to COMPLETE the grid
        String lastResponse = null;
        for (int i = 1; i < 9; i++) {
            int ansId = puzzle.cellAnswers().get(i).iterator().next();
            lastResponse = mvc.perform(post(API + "/today/guesses")
                            .with(user("a@example.test").roles("USER"))
                            .with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"playerId\":" + ansId + "}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.correct").value(true))
                    .andExpect(jsonPath("$.cellIndex").value(i))
                    .andReturn().getResponse().getContentAsString();
        }

        JsonNode completedNode = json.readTree(lastResponse).get("today");
        assertEquals("COMPLETED", completedNode.get("status").asText());
        assertEquals(9, completedNode.get("filledCells").size());
        assertEquals(9, completedNode.get("cellSummaries").size());
        assertEquals(900, completedNode.get("rarityScore").asInt()); // 9 cells x 100%
        assertNotNull(completedNode.get("rarestPick"));

        // 7. Subsequent guess after COMPLETED returns 409 Conflict
        mvc.perform(post(API + "/today/guesses")
                        .with(user("a@example.test").roles("USER"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"playerId\":" + outsideClubPlayerId + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLAY_ALREADY_FINISHED"));
    }

    @Test
    void giveUpRevealsAnswersAndMultiAccountRarityComputesCorrectly() throws Exception {
        // Player A picks cell 0 answer #0
        service.today(101);
        Puzzle puzzle = repository.findPuzzleByDate(LocalDate.of(2026, 12, 1)).orElseThrow();
        List<Integer> cell0Answers = new ArrayList<>(puzzle.cellAnswers().get(0));
        int ans0 = cell0Answers.get(0);
        int ans1 = cell0Answers.get(1);

        var resA = service.submitGuess(101, ans0);
        assertTrue(resA.correct());
        assertEquals(100, resA.rarityPct());

        // Player B picks cell 0 answer #1 (different player -> 1/2 = 50% each!)
        var resB = service.submitGuess(102, ans1);
        assertTrue(resB.correct());
        assertEquals(50, resB.rarityPct());

        // Player B gives up -> status GAVE_UP, rarityScore = 50 + 8*100 = 850, cellSummaries revealed
        mvc.perform(post(API + "/today/give-up")
                        .with(user("b@example.test").roles("USER"))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("GAVE_UP"))
                .andExpect(jsonPath("$.rarityScore").value(850))
                .andExpect(jsonPath("$.cellSummaries.length()").value(9))
                .andExpect(jsonPath("$.cellSummaries[0].answerCount").value(3))
                .andExpect(jsonPath("$.cellSummaries[0].samplePlayer.name").isNotEmpty());

        // Player B cannot guess after GAVE_UP
        mvc.perform(post(API + "/today/guesses")
                        .with(user("b@example.test").roles("USER"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"playerId\":" + outsideClubPlayerId + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLAY_ALREADY_FINISHED"));

        // Player B stats: 1 played, 0 completed, 0 perfect, bestRarityScore = 850
        mvc.perform(get(API + "/stats")
                        .with(user("b@example.test").roles("USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gamesPlayed").value(1))
                .andExpect(jsonPath("$.completedGames").value(0))
                .andExpect(jsonPath("$.perfectGames").value(0))
                .andExpect(jsonPath("$.bestRarityScore").value(850));

        // Player A completes all 9 cells with 0 wrong guesses -> perfect game!
        for (int i = 1; i < 9; i++) {
            service.submitGuess(101, puzzle.cellAnswers().get(i).iterator().next());
        }
        mvc.perform(get(API + "/stats")
                        .with(user("a@example.test").roles("USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gamesPlayed").value(1))
                .andExpect(jsonPath("$.completedGames").value(1))
                .andExpect(jsonPath("$.perfectGames").value(1))
                .andExpect(jsonPath("$.bestRarityScore").value(850)); // 50% on cell 0 + 8 * 100%
    }

    @Test
    void midnightVietnamRolloverCreatesNextDailyPuzzle() {
        time.set(DAY1_2359_VN);
        var day1 = service.today(101);
        assertEquals(1, day1.puzzleNumber());
        assertEquals(LocalDate.of(2026, 12, 1), day1.date());

        time.set(DAY2_0000_VN);
        var day2 = service.today(101);
        assertEquals(2, day2.puzzleNumber());
        assertEquals(LocalDate.of(2026, 12, 2), day2.date());
        assertEquals(PlayStatus.IN_PROGRESS, day2.status());

        var day1Clubs = day1.rows().stream().map(GridData.ClubInfo::id).toList();
        boolean day1HasEngland = day1.cols().stream().anyMatch(GridCriteria::isEngland);
        boolean day2HasEngland = day2.cols().stream().anyMatch(GridCriteria::isEngland);
        day2.rows().forEach(c -> assertFalse(day1Clubs.contains(c.id()), "Day 2 must not reuse Day 1 club " + c.name()));
        assertFalse(day1HasEngland && day2HasEngland, "England must not appear two days in a row");
    }

    @Test
    void concurrentTodayCallsCreateOnlyOneDailyPuzzle() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        try {
            Future<GridData.TodayView> f1 = pool.submit(() -> service.today(101));
            Future<GridData.TodayView> f2 = pool.submit(() -> service.today(102));
            var v1 = f1.get(10, TimeUnit.SECONDS);
            var v2 = f2.get(10, TimeUnit.SECONDS);

            assertEquals(v1.puzzleNumber(), v2.puzzleNumber());
            assertEquals(1, v1.puzzleNumber());
            Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM grid_puzzles", Integer.class);
            assertEquals(1, count);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void allowsCorsPreflightAndPostFromAllowedOriginAndRejectsUnlistedOrigin() throws Exception {
        String allowedOrigin = "https://prismaxi.vercel.app";

        // Preflight OPTIONS for POST /today/guesses
        mvc.perform(options(API + "/today/guesses")
                        .header("Origin", allowedOrigin)
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "Content-Type, X-CSRF-TOKEN, X-PrismaXI-Account-ID"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", allowedOrigin))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));

        // Preflight OPTIONS for POST /today/give-up
        mvc.perform(options(API + "/today/give-up")
                        .header("Origin", allowedOrigin)
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "X-CSRF-TOKEN, X-PrismaXI-Account-ID"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", allowedOrigin))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));

        // Actual POST /today/guesses from allowed origin must succeed (not 403 Invalid CORS request)
        mvc.perform(post(API + "/today/guesses")
                        .header("Origin", allowedOrigin)
                        .header("X-PrismaXI-Account-ID", "101")
                        .with(user("a@example.test").roles("USER"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"playerId\":" + outsideClubPlayerId + "}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", allowedOrigin))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));

        // Unlisted origin must be rejected with 403
        mvc.perform(post(API + "/today/guesses")
                        .header("Origin", "https://evil.example")
                        .header("X-PrismaXI-Account-ID", "101")
                        .with(user("a@example.test").roles("USER"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"playerId\":" + outsideClubPlayerId + "}"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
}
