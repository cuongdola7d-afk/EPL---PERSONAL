package com.premierhub.live;

import com.premierhub.dbidle.MatchWindowSchedule;
import com.premierhub.fpl.FplMappingReader;
import com.premierhub.fpl.FplMappingReader.PlayerMapping;
import com.premierhub.fpl.FplMappingReader.TeamMapping;
import com.premierhub.live.LiveMatchState.GoalEvent;
import com.premierhub.live.LiveMatchState.PlayerEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

@Service
public class LiveScoreService {
    public static final int LEAGUE_ID = 39;
    public static final int SEASON_YEAR = 2026;
    public static final String UNKNOWN_PLAYER_NAME = "Không rõ";
    public static final Duration LEAD_BEFORE_KICKOFF = Duration.ofMinutes(5);
    public static final Duration WINDOW_AFTER_KICKOFF = Duration.ofMinutes(150);
    public static final Duration FT_RETENTION = Duration.ofHours(3);
    /**
     * FPL stays at minute 45 through first-half stoppage time and the break, with no halftime flag. Only after the
     * match has stood at 45 this long is it shown as halftime, leaving room for first-half stoppage time.
     */
    public static final Duration HALFTIME_AFTER_MINUTE_45 = Duration.ofMinutes(5);
    /** On a first sighting at minute 45, the break cannot have started before kickoff + 46 minutes. */
    private static final Duration EARLIEST_MINUTE_45_AFTER_KICKOFF = Duration.ofMinutes(46);
    /** Which source reported the end of a match first (LIVE_TIMING log, and how long FPL is still read). */
    static final String FT_SOURCE_FPL = "FPL";
    static final String FT_SOURCE_DB = "DB";
    private static final Set<String> DB_FINISHED_STATUSES = Set.of("FINISHED", "AWARDED");

    private static final Logger LOG = LoggerFactory.getLogger(LiveScoreService.class);

    private final JdbcTemplate jdbc;
    private final MatchGoalEventRepository goalEventRepository;
    private final FplLiveClient fplClient;
    private final LiveStreamService streamService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final MatchWindowSchedule matchWindow;

    private final Map<Integer, TeamMapping> teamMap;
    private final Map<Integer, PlayerMapping> playerMap;
    private final Map<Integer, Integer> fplElementByPlayerId;
    private final Set<Integer> warnedUnmappedElements = ConcurrentHashMap.newKeySet();
    private final Set<Integer> evictedFtFixtureIds = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Integer, TrackedFixture> trackedFixtures = new ConcurrentHashMap<>();

    private final boolean enabled;
    private final boolean replayEnabled;
    private final List<Path> replayFiles;
    private final AtomicInteger replayIndex = new AtomicInteger(0);

    @Autowired
    public LiveScoreService(
            JdbcTemplate jdbc,
            FplLiveClient fplClient,
            LiveStreamService streamService,
            ObjectMapper objectMapper,
            Environment environment,
            @Value("${PREMIERHUB_LIVE_SCORES_ENABLED:}") String rawEnvEnabled,
            @Value("${premierhub.live.scores.enabled:true}") boolean configuredEnabled,
            @Value("${premierhub.live.replay-dir:}") String replayDir,
            MatchWindowSchedule matchWindow) {
        this(jdbc, fplClient, streamService, objectMapper, Clock.systemUTC(),
                loadBundledTeams(), loadBundledPlayers(),
                resolveEnabled(rawEnvEnabled, configuredEnabled, replayDir),
                replayDir,
                Arrays.asList(environment.getActiveProfiles()),
                matchWindow);
    }

    private static boolean resolveEnabled(String rawEnvEnabled, boolean configuredEnabled, String replayDir) {
        if (rawEnvEnabled != null && !rawEnvEnabled.isBlank()) {
            return Boolean.parseBoolean(rawEnvEnabled.strip());
        }
        if (replayDir != null && !replayDir.isBlank()) {
            return true;
        }
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            if (frame.getClassName().startsWith("org.junit.")) {
                return false;
            }
        }
        return configuredEnabled;
    }

    public LiveScoreService(
            JdbcTemplate jdbc,
            FplLiveClient fplClient,
            LiveStreamService streamService,
            ObjectMapper objectMapper,
            Clock clock,
            Map<Integer, TeamMapping> teamMap,
            Map<Integer, PlayerMapping> playerMap,
            boolean enabled,
            String replayDir,
            List<String> activeProfiles) {
        this(jdbc, fplClient, streamService, objectMapper, clock, teamMap, playerMap, enabled, replayDir, activeProfiles,
                MatchWindowSchedule.alwaysOpen());
    }

    public LiveScoreService(
            JdbcTemplate jdbc,
            FplLiveClient fplClient,
            LiveStreamService streamService,
            ObjectMapper objectMapper,
            Clock clock,
            Map<Integer, TeamMapping> teamMap,
            Map<Integer, PlayerMapping> playerMap,
            boolean enabled,
            String replayDir,
            List<String> activeProfiles,
            MatchWindowSchedule matchWindow) {
        this.matchWindow = matchWindow;
        this.jdbc = jdbc;
        this.goalEventRepository = new MatchGoalEventRepository(jdbc);
        this.fplClient = fplClient;
        this.streamService = streamService;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.teamMap = Map.copyOf(teamMap);
        this.playerMap = Map.copyOf(playerMap);
        Map<Integer, Integer> reversePlayers = new HashMap<>();
        for (Map.Entry<Integer, PlayerMapping> entry : this.playerMap.entrySet()) {
            reversePlayers.putIfAbsent(entry.getValue().playerId(), entry.getKey());
        }
        this.fplElementByPlayerId = Map.copyOf(reversePlayers);
        this.enabled = enabled;

        boolean isProd = activeProfiles != null && activeProfiles.stream()
                .anyMatch(p -> "prod".equalsIgnoreCase(p));
        if (replayDir != null && !replayDir.isBlank()) {
            if (isProd) {
                LOG.error("PREMIERHUB_LIVE_REPLAY_DIR ({}) cannot be enabled when profile 'prod' is active; ignoring replay.",
                        replayDir);
                this.replayEnabled = false;
                this.replayFiles = List.of();
            } else {
                this.replayFiles = discoverReplayFiles(Path.of(replayDir.strip()));
                this.replayEnabled = !this.replayFiles.isEmpty();
                if (this.replayEnabled) {
                    LOG.info("Live score replay mode enabled with {} files from {}",
                            this.replayFiles.size(), replayDir);
                } else {
                    LOG.warn("PREMIERHUB_LIVE_REPLAY_DIR ({}) contains no fixture JSON files.", replayDir);
                }
            }
        } else {
            this.replayEnabled = false;
            this.replayFiles = List.of();
        }
    }

    public boolean isReplayEnabled() {
        return replayEnabled;
    }

    public List<LiveMatchState> currentMatches() {
        evictExpiredFullTimeMatches(Instant.now(clock));
        List<LiveMatchState> list = new ArrayList<>();
        for (TrackedFixture tracked : trackedFixtures.values()) {
            list.add(tracked.state());
        }
        list.sort(Comparator.comparingInt(LiveMatchState::fixtureId));
        return List.copyOf(list);
    }

    /**
     * A tracked match together with the time of its last successful FPL read (or replay step). Unlike
     * {@link LiveMatchState#updatedAt()}, {@code fetchedAt} advances on every successful read, also when nothing
     * changed, and never on a failed read. Both come from the same stored object, so they always belong together.
     */
    public record FetchedMatch(LiveMatchState state, Instant fetchedAt) { }

    /** Same matches as {@link #currentMatches()}, each paired with its fetch time. */
    public List<FetchedMatch> currentMatchesWithFetchTime() {
        evictExpiredFullTimeMatches(Instant.now(clock));
        List<FetchedMatch> list = new ArrayList<>();
        for (TrackedFixture tracked : trackedFixtures.values()) {
            list.add(new FetchedMatch(tracked.state(), tracked.fetchedAt()));
        }
        list.sort(Comparator.comparingInt(match -> match.state().fixtureId()));
        return List.copyOf(list);
    }

    @Scheduled(fixedDelayString = "${premierhub.live.poll-interval-ms:30000}",
               initialDelayString = "${premierhub.live.poll-initial-delay-ms:5000}")
    public void scheduledPoll() {
        if (!enabled || replayEnabled) {
            return;
        }
        pollOnce();
    }

    @Scheduled(fixedDelayString = "${premierhub.live.replay-interval-ms:3000}",
               initialDelayString = "${premierhub.live.replay-initial-delay-ms:2000}")
    public void scheduledReplayStep() {
        if (!enabled || !replayEnabled) {
            return;
        }
        replayNextStep();
    }

    public synchronized boolean pollOnce() {
        Instant now = Instant.now(clock);
        evictExpiredFullTimeMatches(now);
        // Outside match hours with nothing live in memory: leave the database asleep (see MatchWindowSchedule).
        if (!matchWindow.inMatchWindow(now) && !tracksLiveMatch()) {
            return false;
        }

        List<DbFixture> dbFixtures = loadSeasonFixtures();
        if (dbFixtures.isEmpty()) {
            return false;
        }
        // football-data may report the end before FPL: applied from the same read, also when FPL then fails.
        applyDbFinished(dbFixtures, now);

        Integer activeGameweek = findActiveGameweek(dbFixtures, now);
        if (activeGameweek == null) {
            return false;
        }

        Optional<String> jsonOpt = fplClient.fetchEventFixtures(activeGameweek);
        if (jsonOpt.isEmpty()) {
            return false;
        }
        processFixturesJson(jsonOpt.get(), dbFixtures, now, false);
        return true;
    }

    private boolean tracksLiveMatch() {
        for (TrackedFixture tracked : trackedFixtures.values()) {
            if (LiveMatchState.STATUS_LIVE.equals(tracked.state().status())) {
                return true;
            }
        }
        return false;
    }

    public synchronized boolean replayNextStep() {
        if (!replayEnabled || replayFiles.isEmpty()) {
            return false;
        }
        int idx = replayIndex.get();
        if (idx >= replayFiles.size()) {
            return false;
        }
        Path file = replayFiles.get(idx);
        replayIndex.incrementAndGet();
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            Instant now = Instant.now(clock);
            evictExpiredFullTimeMatches(now);
            List<DbFixture> dbFixtures = loadSeasonFixtures();
            LOG.info("Live score replay step {}/{}: {}", idx + 1, replayFiles.size(), file.getFileName());
            processFixturesJson(json, dbFixtures, now, true);
            return true;
        } catch (IOException ex) {
            LOG.warn("Failed to read replay file {}: {}", file, ex.getMessage());
            return false;
        }
    }

    public synchronized void processFixturesJson(String json, boolean isReplay) {
        Instant now = Instant.now(clock);
        evictExpiredFullTimeMatches(now);
        List<DbFixture> dbFixtures = loadSeasonFixtures();
        if (!isReplay) {
            applyDbFinished(dbFixtures, now);
        }
        processFixturesJson(json, dbFixtures, now, isReplay);
    }

    /**
     * Whichever source reports the end first wins. A tracked match that the DB (football-data) already marks
     * finished moves to FT with the DB final score (the current score when the DB has none), and is broadcast
     * like an FPL full time. A finished match never goes back to LIVE.
     */
    private void applyDbFinished(List<DbFixture> dbFixtures, Instant now) {
        if (trackedFixtures.isEmpty()) {
            return;
        }
        Map<Integer, DbFixture> byId = new HashMap<>();
        for (DbFixture db : dbFixtures) {
            byId.put(db.id(), db);
        }
        for (Map.Entry<Integer, TrackedFixture> entry : trackedFixtures.entrySet()) {
            DbFixture db = byId.get(entry.getKey());
            if (db == null || !isDbFinished(db)) {
                continue;
            }
            TrackedFixture tracked = entry.getValue();
            LiveMatchState state = tracked.state();
            boolean alreadyFt = LiveMatchState.STATUS_FT.equals(state.status());
            boolean dbHasScore = db.homeGoals() != null && db.awayGoals() != null;
            Integer home = dbHasScore ? db.homeGoals() : state.homeScore();
            Integer away = dbHasScore ? db.awayGoals() : state.awayScore();
            if (alreadyFt && Objects.equals(home, state.homeScore()) && Objects.equals(away, state.awayScore())) {
                continue;
            }
            LiveMatchState finished = new LiveMatchState(state.fixtureId(), LiveMatchState.STATUS_FT, state.minute(),
                    home, away, state.goals(), state.assists(), state.redCards(), now, state.source(), false);
            String ftSource = alreadyFt ? tracked.ftSource() : FT_SOURCE_DB;
            Instant ftReachedAt = alreadyFt && tracked.ftReachedAt() != null ? tracked.ftReachedAt() : now;
            trackedFixtures.put(entry.getKey(), new TrackedFixture(finished, tracked.trackedGoals(), ftReachedAt,
                    tracked.reached45At(), tracked.reached90At(), tracked.fetchedAt(), ftSource,
                    tracked.fplFinished()));
            if (!alreadyFt) {
                LOG.info("LIVE_TIMING fixture={} {} vs {} event=FT score={} kickoffAgo={} after90={} fplMinute={} seenLive={} ftSource={}",
                        db.id(), teamName(db.homeClubId()), teamName(db.awayClubId()), formatScore(home, away),
                        formatMinutesBetween(db.kickoffUtc(), now), formatMinutesBetween(tracked.reached90At(), now),
                        state.minute(), LiveMatchState.STATUS_LIVE.equals(state.status()), ftSource);
            }
            streamService.broadcast("score", finished);
        }
    }

    private static boolean isDbFinished(DbFixture db) {
        return db.status() != null && DB_FINISHED_STATUSES.contains(db.status().toUpperCase(java.util.Locale.ROOT));
    }

    private String teamName(int clubId) {
        for (TeamMapping team : teamMap.values()) {
            if (team.clubId() == clubId) {
                return team.fplName();
            }
        }
        return Integer.toString(clubId);
    }

    private static String formatScore(Integer home, Integer away) {
        return (home == null ? "?" : home) + "-" + (away == null ? "?" : away);
    }

    private void processFixturesJson(String json, List<DbFixture> dbFixtures, Instant now, boolean isReplay) {
        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (RuntimeException ex) {
            LOG.warn("Invalid FPL fixtures JSON payload: {}", ex.getMessage());
            return;
        }
        if (root == null || !root.isArray()) {
            LOG.warn("Expected JSON array from FPL fixtures endpoint");
            return;
        }

        Map<ClubPair, DbFixture> dbByPair = new HashMap<>();
        for (DbFixture db : dbFixtures) {
            dbByPair.put(new ClubPair(db.homeClubId(), db.awayClubId()), db);
        }

        for (int i = 0; i < root.size(); i++) {
            JsonNode node = root.get(i);
            if (node == null || !node.isObject()) {
                continue;
            }
            int teamH = node.path("team_h").asInt(-1);
            int teamA = node.path("team_a").asInt(-1);
            TeamMapping homeTeam = teamMap.get(teamH);
            TeamMapping awayTeam = teamMap.get(teamA);
            if (homeTeam == null || awayTeam == null) {
                continue;
            }
            DbFixture dbFixture = dbByPair.get(new ClubPair(homeTeam.clubId(), awayTeam.clubId()));
            if (dbFixture == null) {
                continue;
            }

            boolean started = node.path("started").asBoolean(false);
            boolean finishedProvisional = node.path("finished_provisional").asBoolean(false);
            boolean finished = node.path("finished").asBoolean(false);
            int minute = Math.max(0, node.path("minutes").asInt(0));
            Integer homeScore = nullableInt(node.get("team_h_score"));
            Integer awayScore = nullableInt(node.get("team_a_score"));
            Instant kickoff = parseKickoff(node.get("kickoff_time"), dbFixture);

            String fplStatus = (finishedProvisional || finished)
                    ? LiveMatchState.STATUS_FT
                    : started ? LiveMatchState.STATUS_LIVE : LiveMatchState.STATUS_PRE;

            TrackedFixture existing = trackedFixtures.get(dbFixture.id());
            // Whichever source reports the end first wins, and FT never goes back to LIVE (FPL may still say 90').
            boolean dbFinished = !isReplay && isDbFinished(dbFixture);
            boolean existingFt = existing != null && LiveMatchState.STATUS_FT.equals(existing.state().status());
            String status = (existingFt || dbFinished) ? LiveMatchState.STATUS_FT : fplStatus;
            // Score: football-data's final score once it reports the end; a DB full time without a score keeps
            // the score it had; otherwise FPL. Goal events are still compared with the FPL score below.
            Integer stateHomeScore = homeScore;
            Integer stateAwayScore = awayScore;
            if (dbFinished && dbFixture.homeGoals() != null && dbFixture.awayGoals() != null) {
                stateHomeScore = dbFixture.homeGoals();
                stateAwayScore = dbFixture.awayGoals();
            } else if (existingFt && FT_SOURCE_DB.equals(existing.ftSource())) {
                stateHomeScore = existing.state().homeScore();
                stateAwayScore = existing.state().awayScore();
            }
            if (!shouldTrackFixture(status, existing, dbFixture, kickoff, now, isReplay)) {
                continue;
            }

            boolean isInitialSighting = (existing == null);
            List<TrackedGoal> previousGoals = existing != null
                    ? existing.trackedGoals()
                    : (isReplay ? List.of() : loadPersistedTrackedGoals(dbFixture));
            List<TrackedGoal> updatedGoals = extractGoals(node.get("stats"), minute, isInitialSighting,
                    previousGoals, dbFixture.id());
            if (!isReplay && shouldSyncGoalEvents(node.get("stats"), homeScore, awayScore)) {
                List<MatchGoalEventRepository.GoalRecord> goalRecords = updatedGoals.stream()
                        .map(g -> new MatchGoalEventRepository.GoalRecord(
                                "home".equals(g.side()) ? dbFixture.homeClubId() : dbFixture.awayClubId(),
                                g.playerId(),
                                g.approxMinute(),
                                g.ownGoal() ? MatchGoalEventRepository.TYPE_OWN_GOAL : MatchGoalEventRepository.TYPE_GOAL,
                                g.occurrence()))
                        .toList();
                goalEventRepository.syncFixtureGoals(dbFixture.id(), goalRecords, now);
            }
            List<GoalEvent> goalEvents = updatedGoals.stream()
                    .map(TrackedGoal::toEvent)
                    .toList();

            List<PlayerEvent> assists = extractPlayerEvents(node.get("stats"), "assists", minute, isInitialSighting,
                    existing == null ? List.of() : existing.state().assists(), dbFixture.id());
            List<PlayerEvent> redCards = extractPlayerEvents(node.get("stats"), "red_cards", minute, isInitialSighting,
                    existing == null ? List.of() : existing.state().redCards(), dbFixture.id());

            boolean liveAt45 = LiveMatchState.STATUS_LIVE.equals(status) && minute == 45;
            Instant reached45At = existing != null ? existing.reached45At() : null;
            if (liveAt45 && reached45At == null) {
                reached45At = isInitialSighting ? initialMinute45Mark(kickoff, now) : now;
            }
            boolean halftime = liveAt45
                    && Duration.between(reached45At, now).compareTo(HALFTIME_AFTER_MINUTE_45) >= 0;

            LiveMatchState newState = new LiveMatchState(
                    dbFixture.id(),
                    status,
                    minute,
                    stateHomeScore,
                    stateAwayScore,
                    goalEvents,
                    assists,
                    redCards,
                    now,
                    LiveMatchState.SOURCE_FPL,
                    halftime
            );

            Instant ftReachedAt = null;
            String ftSource = null;
            if (LiveMatchState.STATUS_FT.equals(status)) {
                ftReachedAt = (existing != null && existing.ftReachedAt() != null) ? existing.ftReachedAt() : now;
                ftSource = existingFt && existing.ftSource() != null ? existing.ftSource()
                        : LiveMatchState.STATUS_FT.equals(fplStatus) ? FT_SOURCE_FPL : FT_SOURCE_DB;
            }
            boolean fplFinished = (existing != null && existing.fplFinished())
                    || LiveMatchState.STATUS_FT.equals(fplStatus);

            Instant reached90At = existing != null ? existing.reached90At() : null;
            boolean justReached90 = false;
            if (LiveMatchState.STATUS_LIVE.equals(status) && minute >= 90 && reached90At == null) {
                reached90At = now;
                justReached90 = true;
            }

            boolean justReachedFt = LiveMatchState.STATUS_FT.equals(status)
                    && (existing == null || !LiveMatchState.STATUS_FT.equals(existing.state().status()));

            boolean changed = existing == null || !newState.sameContentAs(existing.state());
            LiveMatchState stateToStore = changed ? newState : existing.state();
            trackedFixtures.put(dbFixture.id(),
                    new TrackedFixture(stateToStore, updatedGoals, ftReachedAt, reached45At, reached90At, now,
                            ftSource, fplFinished));

            if (!isReplay) {
                if (justReached90) {
                    LOG.info("LIVE_TIMING fixture={} {} vs {} event=MINUTE_90 kickoffAgo={} fplMinute={}",
                            dbFixture.id(), homeTeam.fplName(), awayTeam.fplName(),
                            formatMinutesBetween(kickoff, now), minute);
                }
                if (justReachedFt) {
                    boolean seenLive = existing != null && LiveMatchState.STATUS_LIVE.equals(existing.state().status());
                    String score = formatScore(stateHomeScore, stateAwayScore);
                    LOG.info("LIVE_TIMING fixture={} {} vs {} event=FT score={} kickoffAgo={} after90={} fplMinute={} seenLive={} ftSource={}",
                            dbFixture.id(), homeTeam.fplName(), awayTeam.fplName(),
                            score, formatMinutesBetween(kickoff, now), formatMinutesBetween(reached90At, now),
                            minute, seenLive, ftSource);
                }
            }

            if (changed) {
                streamService.broadcast("score", newState);
            }
        }
    }

    /**
     * First time this backend sees a match already at minute 45 (for example right after a restart): the match
     * reached 45 no later than now, and no earlier than kickoff + 46 minutes. The earlier of the two is used, so a
     * restart during the break shows halftime at once, while one during stoppage time still waits.
     */
    private static Instant initialMinute45Mark(Instant kickoff, Instant now) {
        if (kickoff == null) {
            return now;
        }
        Instant earliest = kickoff.plus(EARLIEST_MINUTE_45_AFTER_KICKOFF);
        return earliest.isBefore(now) ? earliest : now;
    }

    private boolean shouldTrackFixture(String status, TrackedFixture existing, DbFixture dbFixture,
                                       Instant kickoff, Instant now, boolean isReplay) {
        if (isReplay) {
            return existing != null || LiveMatchState.STATUS_LIVE.equals(status);
        }
        if (evictedFtFixtureIds.contains(dbFixture.id())) {
            return false;
        }
        boolean currentlyLiveInMemory = existing != null
                && LiveMatchState.STATUS_LIVE.equals(existing.state().status());
        boolean inKickoffWindow = kickoff != null && isKickoffInWindow(kickoff, now);
        return currentlyLiveInMemory || inKickoffWindow;
    }

    private Integer findActiveGameweek(List<DbFixture> dbFixtures, Instant now) {
        // 1. Any currently LIVE tracked fixture takes priority
        for (TrackedFixture tracked : trackedFixtures.values()) {
            if (LiveMatchState.STATUS_LIVE.equals(tracked.state().status())) {
                for (DbFixture db : dbFixtures) {
                    if (db.id() == tracked.state().fixtureId()) {
                        return db.gameweek();
                    }
                }
            }
        }

        // 2. A match the DB finished before FPL: keep reading FPL until FPL also finishes it or the 150-minute
        //    window ends, so a last-minute scorer still reaches the goal list.
        for (DbFixture db : dbFixtures) {
            TrackedFixture tracked = trackedFixtures.get(db.id());
            if (tracked != null && LiveMatchState.STATUS_FT.equals(tracked.state().status())
                    && FT_SOURCE_DB.equals(tracked.ftSource()) && !tracked.fplFinished()
                    && db.kickoffUtc() != null && isKickoffInWindow(db.kickoffUtc(), now)) {
                return db.gameweek();
            }
        }

        // 3. Otherwise check DB fixtures with now in [kickoff - 5m, kickoff + 150m] that are not yet FT
        Integer candidateGw = null;
        for (DbFixture db : dbFixtures) {
            if ("FINISHED".equalsIgnoreCase(db.status())) {
                continue;
            }
            TrackedFixture tracked = trackedFixtures.get(db.id());
            if (tracked != null && LiveMatchState.STATUS_FT.equals(tracked.state().status())) {
                continue;
            }
            if (db.kickoffUtc() != null && isKickoffInWindow(db.kickoffUtc(), now)) {
                if (candidateGw == null || db.gameweek() < candidateGw) {
                    candidateGw = db.gameweek();
                }
            }
        }
        return candidateGw;
    }

    /**
     * Checks whether {@code now} falls within the active live polling window of a fixture:
     * from 5 minutes before kickoff ({@code kickoff - 5m}) up to 150 minutes after kickoff ({@code kickoff + 150m}).
     */
    public static boolean isKickoffInWindow(Instant kickoff, Instant now) {
        Instant windowStart = kickoff.minus(LEAD_BEFORE_KICKOFF);
        Instant windowEnd = kickoff.plus(WINDOW_AFTER_KICKOFF);
        return !now.isBefore(windowStart) && !now.isAfter(windowEnd);
    }

    private void evictExpiredFullTimeMatches(Instant now) {
        for (Map.Entry<Integer, TrackedFixture> entry : trackedFixtures.entrySet()) {
            TrackedFixture tracked = entry.getValue();
            if (LiveMatchState.STATUS_FT.equals(tracked.state().status()) && tracked.ftReachedAt() != null) {
                if (Duration.between(tracked.ftReachedAt(), now).compareTo(FT_RETENTION) >= 0) {
                    if (trackedFixtures.remove(entry.getKey(), tracked)) {
                        evictedFtFixtureIds.add(entry.getKey());
                    }
                }
            }
        }
    }

    private List<TrackedGoal> extractGoals(JsonNode statsNode, int currentMinute, boolean isInitialSighting,
                                           List<TrackedGoal> previousGoals, int fixtureId) {
        if (statsNode == null || !statsNode.isArray()) {
            return List.of();
        }
        Map<GoalKey, Integer> counts = new LinkedHashMap<>();
        for (int i = 0; i < statsNode.size(); i++) {
            JsonNode stat = statsNode.get(i);
            String identifier = stat.path("identifier").asText("");
            if ("goals_scored".equals(identifier)) {
                collectGoalCounts(stat.get("h"), "home", false, counts);
                collectGoalCounts(stat.get("a"), "away", false, counts);
            } else if ("own_goals".equals(identifier)) {
                // Own goal by home team ("h") awards a goal to "away"; own goal by away ("a") awards to "home"
                collectGoalCounts(stat.get("h"), "away", true, counts);
                collectGoalCounts(stat.get("a"), "home", true, counts);
            }
        }
        if (counts.isEmpty()) {
            return List.of();
        }

        List<TrackedGoal> retained = new ArrayList<>();
        Map<GoalKey, Integer> keptSoFar = new HashMap<>();

        // Keep existing goal occurrences in their original order up to the current count
        for (TrackedGoal prev : previousGoals) {
            GoalKey key = matchPreviousGoalKey(prev, counts, fixtureId);
            if (key == null) {
                continue;
            }
            int targetCount = counts.getOrDefault(key, 0);
            int seen = keptSoFar.getOrDefault(key, 0);
            if (seen < targetCount) {
                keptSoFar.put(key, seen + 1);
                ResolvedPlayer resolved = resolvePlayer(key.fplElementId(), fixtureId);
                retained.add(new TrackedGoal(key.fplElementId(), resolved.playerId(), resolved.playerName(),
                        key.side(), key.ownGoal(), seen + 1, prev.approxMinute()));
            }
        }

        // Goals already present at first sighting have unknown minute (null); goals appearing later get currentMinute
        Integer newGoalMinute = isInitialSighting ? null : currentMinute;
        for (Map.Entry<GoalKey, Integer> entry : counts.entrySet()) {
            GoalKey key = entry.getKey();
            int targetCount = entry.getValue();
            int alreadyKept = keptSoFar.getOrDefault(key, 0);
            if (alreadyKept < targetCount) {
                ResolvedPlayer player = resolvePlayer(key.fplElementId(), fixtureId);
                for (int occ = alreadyKept + 1; occ <= targetCount; occ++) {
                    retained.add(new TrackedGoal(key.fplElementId(), player.playerId(), player.playerName(),
                            key.side(), key.ownGoal(), occ, newGoalMinute));
                }
            }
        }
        return List.copyOf(retained);
    }

    private GoalKey matchPreviousGoalKey(TrackedGoal prev, Map<GoalKey, Integer> counts, int fixtureId) {
        if (prev.fplElementId() > 0) {
            GoalKey direct = new GoalKey(prev.fplElementId(), prev.side(), prev.ownGoal());
            if (counts.containsKey(direct)) {
                return direct;
            }
        }
        for (GoalKey candidate : counts.keySet()) {
            if (!candidate.side().equals(prev.side()) || candidate.ownGoal() != prev.ownGoal()) {
                continue;
            }
            Integer candidatePlayerId = resolvePlayer(candidate.fplElementId(), fixtureId).playerId();
            if (Objects.equals(candidatePlayerId, prev.playerId())) {
                return candidate;
            }
        }
        return null;
    }

    private List<TrackedGoal> loadPersistedTrackedGoals(DbFixture dbFixture) {
        List<MatchGoalEventRepository.StoredGoalEvent> stored = goalEventRepository.findByFixture(dbFixture.id());
        if (stored.isEmpty()) {
            return List.of();
        }
        List<TrackedGoal> restored = new ArrayList<>(stored.size());
        for (MatchGoalEventRepository.StoredGoalEvent e : stored) {
            String side = e.clubId() == dbFixture.homeClubId() ? "home" : "away";
            boolean ownGoal = MatchGoalEventRepository.TYPE_OWN_GOAL.equals(e.goalType());
            int fplElementId = e.playerId() == null ? -1 : fplElementByPlayerId.getOrDefault(e.playerId(), -1);
            String playerName = e.playerName();
            if (playerName == null && fplElementId > 0) {
                PlayerMapping mapped = playerMap.get(fplElementId);
                if (mapped != null) {
                    playerName = mapped.playerName();
                }
            }
            if (playerName == null) {
                playerName = UNKNOWN_PLAYER_NAME;
            }
            restored.add(new TrackedGoal(fplElementId, e.playerId(), playerName, side, ownGoal, e.seq(), e.minute()));
        }
        return restored;
    }

    private static boolean shouldSyncGoalEvents(JsonNode statsNode, Integer homeScore, Integer awayScore) {
        if (statsNode != null && statsNode.isArray()) {
            for (int i = 0; i < statsNode.size(); i++) {
                String id = statsNode.get(i).path("identifier").asText("");
                if ("goals_scored".equals(id) || "own_goals".equals(id)) {
                    return true;
                }
            }
        }
        return homeScore != null && awayScore != null && (homeScore + awayScore) == 0;
    }

    private static void collectGoalCounts(JsonNode arrayNode, String benefitingSide,
                                          boolean ownGoal, Map<GoalKey, Integer> counts) {
        if (arrayNode == null || !arrayNode.isArray()) {
            return;
        }
        for (int i = 0; i < arrayNode.size(); i++) {
            JsonNode item = arrayNode.get(i);
            int element = item.path("element").asInt(-1);
            int value = item.path("value").asInt(0);
            if (element > 0 && value > 0) {
                GoalKey key = new GoalKey(element, benefitingSide, ownGoal);
                counts.merge(key, value, Integer::sum);
            }
        }
    }

    private List<PlayerEvent> extractPlayerEvents(JsonNode statsNode, String targetIdentifier,
                                                  int currentMinute, boolean isInitialSighting,
                                                  List<PlayerEvent> previousEvents, int fixtureId) {
        if (statsNode == null || !statsNode.isArray()) {
            return List.of();
        }
        Map<String, Integer> previousMinutes = new HashMap<>();
        for (PlayerEvent prev : previousEvents) {
            String key = prev.fplElementId() + ":" + prev.side();
            if (!previousMinutes.containsKey(key)) {
                previousMinutes.put(key, prev.approxMinute());
            }
        }

        List<PlayerEvent> events = new ArrayList<>();
        for (int i = 0; i < statsNode.size(); i++) {
            JsonNode stat = statsNode.get(i);
            if (!targetIdentifier.equals(stat.path("identifier").asText(""))) {
                continue;
            }
            collectSidePlayerEvents(stat.get("h"), "home", currentMinute, isInitialSighting, previousMinutes, fixtureId, events);
            collectSidePlayerEvents(stat.get("a"), "away", currentMinute, isInitialSighting, previousMinutes, fixtureId, events);
        }
        return List.copyOf(events);
    }

    private void collectSidePlayerEvents(JsonNode arrayNode, String side, int currentMinute,
                                         boolean isInitialSighting, Map<String, Integer> previousMinutes,
                                         int fixtureId, List<PlayerEvent> out) {
        if (arrayNode == null || !arrayNode.isArray()) {
            return;
        }
        for (int i = 0; i < arrayNode.size(); i++) {
            JsonNode item = arrayNode.get(i);
            int element = item.path("element").asInt(-1);
            int count = item.path("value").asInt(0);
            if (element <= 0 || count <= 0) {
                continue;
            }
            ResolvedPlayer player = resolvePlayer(element, fixtureId);
            String key = element + ":" + side;
            Integer approxMin = previousMinutes.containsKey(key)
                    ? previousMinutes.get(key)
                    : (isInitialSighting ? null : currentMinute);
            out.add(new PlayerEvent(player.playerId(), element, player.playerName(), side, count, approxMin));
        }
    }

    private ResolvedPlayer resolvePlayer(int fplElementId, int fixtureId) {
        PlayerMapping mapped = playerMap.get(fplElementId);
        if (mapped != null) {
            return new ResolvedPlayer(mapped.playerId(), mapped.playerName());
        }
        if (warnedUnmappedElements.add(fplElementId)) {
            LOG.warn("Unmapped FPL element {} in live fixture {}; displaying as '{}'",
                    fplElementId, fixtureId, UNKNOWN_PLAYER_NAME);
        }
        return new ResolvedPlayer(null, UNKNOWN_PLAYER_NAME);
    }

    private List<DbFixture> loadSeasonFixtures() {
        return jdbc.query("""
                SELECT f.id, f.gameweek, f.home_club_id, f.away_club_id, f.match_date, f.status,
                       f.home_goals, f.away_goals, p.kickoff_utc
                FROM fixtures f
                LEFT JOIN football_data_fixtures p ON p.fixture_id = f.id
                WHERE f.league_id = ? AND f.season_year = ?
                ORDER BY f.id
                """, (rs, row) -> {
            String kickoffRaw = rs.getString("kickoff_utc");
            Instant kickoffUtc = null;
            if (kickoffRaw != null && !kickoffRaw.isBlank()) {
                try {
                    kickoffUtc = Instant.parse(kickoffRaw.strip());
                } catch (RuntimeException ignored) {
                }
            }
            return new DbFixture(
                    rs.getInt("id"),
                    rs.getInt("gameweek"),
                    rs.getInt("home_club_id"),
                    rs.getInt("away_club_id"),
                    rs.getDate("match_date").toLocalDate(),
                    rs.getString("status"),
                    rs.getObject("home_goals", Integer.class),
                    rs.getObject("away_goals", Integer.class),
                    kickoffUtc
            );
        }, LEAGUE_ID, SEASON_YEAR);
    }

    private static Instant parseKickoff(JsonNode kickoffNode, DbFixture dbFixture) {
        if (kickoffNode != null && kickoffNode.isString() && !kickoffNode.stringValue().isBlank()) {
            try {
                return Instant.parse(kickoffNode.stringValue().strip());
            } catch (RuntimeException ignored) {
            }
        }
        return dbFixture.kickoffUtc();
    }

    private static String formatMinutesBetween(Instant start, Instant end) {
        if (start == null || end == null) {
            return "?";
        }
        return Long.toString(Math.floorDiv(Duration.between(start, end).getSeconds(), 60L));
    }

    private static Integer nullableInt(JsonNode node) {
        if (node == null || node.isNull() || !node.isIntegralNumber()) {
            return null;
        }
        return node.intValue();
    }

    private static List<Path> discoverReplayFiles(Path dir) {
        Path target = Files.isDirectory(dir.resolve("fixtures")) ? dir.resolve("fixtures") : dir;
        if (!Files.isDirectory(target)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(target)) {
            return stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        } catch (IOException ex) {
            LOG.warn("Cannot list replay directory {}: {}", target, ex.getMessage());
            return List.of();
        }
    }

    private static Map<Integer, TeamMapping> loadBundledTeams() {
        try {
            return new FplMappingReader().readBundledTeams();
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot load bundled FPL team-map.csv", ex);
        }
    }

    private static Map<Integer, PlayerMapping> loadBundledPlayers() {
        try {
            return new FplMappingReader().readBundledPlayers();
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot load bundled FPL player-map.csv", ex);
        }
    }

    private record DbFixture(int id, int gameweek, int homeClubId, int awayClubId,
                             LocalDate matchDate, String status, Integer homeGoals, Integer awayGoals,
                             Instant kickoffUtc) {
    }

    private record ClubPair(int homeClubId, int awayClubId) {
    }

    private record GoalKey(int fplElementId, String side, boolean ownGoal) {
    }

    private record ResolvedPlayer(Integer playerId, String playerName) {
    }

    private record TrackedGoal(int fplElementId, Integer playerId, String playerName,
                               String side, boolean ownGoal, int occurrence, Integer approxMinute) {
        GoalEvent toEvent() {
            return new GoalEvent(playerId, fplElementId, playerName, side, ownGoal, approxMinute);
        }
    }

    /**
     * {@code ftSource}: which source reported the end first (null before FT). {@code fplFinished}: FPL itself has
     * reported the end (finished_provisional or finished), after which a DB-first full time stops reading FPL.
     */
    private record TrackedFixture(LiveMatchState state, List<TrackedGoal> trackedGoals,
                                  Instant ftReachedAt, Instant reached45At, Instant reached90At,
                                  Instant fetchedAt, String ftSource, boolean fplFinished) {
    }
}
