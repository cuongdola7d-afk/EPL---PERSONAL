package com.premierhub.minigame.grid;

import com.premierhub.minigame.grid.GridData.CellSummaryView;
import com.premierhub.minigame.grid.GridData.FilledCellView;
import com.premierhub.minigame.grid.GridData.GuessResultView;
import com.premierhub.minigame.grid.GridData.InfoView;
import com.premierhub.minigame.grid.GridData.Play;
import com.premierhub.minigame.grid.GridData.PlayCell;
import com.premierhub.minigame.grid.GridData.PlayStatus;
import com.premierhub.minigame.grid.GridData.PlayerSummary;
import com.premierhub.minigame.grid.GridData.Puzzle;
import com.premierhub.minigame.grid.GridData.RarestPickView;
import com.premierhub.minigame.grid.GridData.SamplePlayerView;
import com.premierhub.minigame.grid.GridData.StatsView;
import com.premierhub.minigame.grid.GridData.TodayView;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
@ConditionalOnProperty(name = "premierhub.grid.enabled", havingValue = "true")
public class GridService {
    public static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    public static final int LOOKBACK_DAYS = 60;
    private static final long ABSENT_PUZZLE_TTL_SECONDS = 30;

    private final GridRepository repository;
    private final Clock clock;
    private final TransactionTemplate requiresNewTx;
    private final Map<LocalDate, Puzzle> puzzleCache = new ConcurrentHashMap<>();
    private final Map<LocalDate, Object> creationLocks = new ConcurrentHashMap<>();
    private volatile LocalDate absentPuzzleDate;
    private volatile Instant absentPuzzleCheckedAt;

    public GridService(GridRepository repository,
                       @Qualifier("gridClock") Clock clock,
                       PlatformTransactionManager txManager) {
        this.repository = repository;
        this.clock = clock;
        this.requiresNewTx = new TransactionTemplate(txManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public record TimedInfoResult(InfoView view, String serverTiming) { }
    public record TimedGuessResult(GuessResultView view, String serverTiming) { }

    public InfoView info() {
        return infoTimed().view();
    }

    public TimedInfoResult infoTimed() {
        long tStart = System.nanoTime();
        Instant now = clock.instant();
        LocalDate today = today(now);
        Puzzle existing = puzzleCache.get(today);
        boolean cacheHit = false;
        long dbNs = 0L;
        if (existing != null) {
            cacheHit = true;
        } else if (today.equals(absentPuzzleDate)
                && absentPuzzleCheckedAt != null
                && !now.isAfter(absentPuzzleCheckedAt.plusSeconds(ABSENT_PUZZLE_TTL_SECONDS))) {
            cacheHit = true;
        } else {
            long tDbStart = System.nanoTime();
            existing = repository.findPuzzleByDate(today).orElse(null);
            dbNs = System.nanoTime() - tDbStart;
            if (existing != null) {
                cachePuzzle(existing);
            } else {
                absentPuzzleDate = today;
                absentPuzzleCheckedAt = now;
            }
        }
        InfoView view = new InfoView(
                true,
                existing == null ? null : existing.puzzleNumber(),
                today,
                nextDay(today),
                now
        );
        long totalNs = System.nanoTime() - tStart;
        String timing = cacheHit
                ? String.format(Locale.ROOT, "cache;desc=\"hit\", total;dur=%.2f", nsToMs(totalNs))
                : String.format(Locale.ROOT, "cache;desc=\"miss\", db;dur=%.2f, total;dur=%.2f", nsToMs(dbNs), nsToMs(totalNs));
        return new TimedInfoResult(view, timing);
    }

    @Transactional
    public TodayView today(long accountId) {
        Instant now = clock.instant();
        LocalDate today = today(now);
        Puzzle puzzle = ensureDailyPuzzle(today, now);
        Play play = findOrCreatePlay(puzzle.id(), accountId, now);
        List<PlayCell> cells = repository.findPlayCells(play.id());
        Map<Integer, Map<Integer, Integer>> counts = repository.cellPickCounts(puzzle.id());
        return buildTodayView(puzzle, play, cells, counts, now);
    }

    @Transactional
    public GuessResultView submitGuess(long accountId, Integer playerId) {
        return submitGuessTimed(accountId, playerId).view();
    }

    @Transactional
    public TimedGuessResult submitGuessTimed(long accountId, Integer playerId) {
        long tStart = System.nanoTime();
        if (playerId == null || playerId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "GRID_INPUT");
        }
        Instant now = clock.instant();
        LocalDate today = today(now);
        Puzzle puzzle = ensureDailyPuzzle(today, now);
        Play play = findOrCreatePlay(puzzle.id(), accountId, now);

        if (play.status() != PlayStatus.IN_PROGRESS) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "PLAY_ALREADY_FINISHED");
        }

        List<PlayCell> cells = new ArrayList<>(repository.findPlayCells(play.id()));
        boolean alreadyUsed = cells.stream().anyMatch(c -> c.playerId() == playerId);
        if (alreadyUsed) {
            Map<Integer, Map<Integer, Integer>> counts = repository.cellPickCounts(puzzle.id());
            TodayView view = buildTodayView(puzzle, play, cells, counts, now);
            return timedGuess(new GuessResultView(false, "ALREADY_USED", null, null, view), tStart);
        }

        if (!repository.playerExists(playerId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "PLAYER_NOT_FOUND");
        }

        // Find matching cell in snapshot
        int matchedCell = -1;
        for (int i = 0; i < 9; i++) {
            if (puzzle.cellAnswers().get(i).contains(playerId)) {
                matchedCell = i;
                break;
            }
        }

        if (matchedCell >= 0) {
            final int targetCell = matchedCell;
            boolean cellTaken = cells.stream().anyMatch(c -> c.cellIndex() == targetCell);
            if (cellTaken) {
                Play updated = new Play(play.id(), play.puzzleId(), play.accountId(), play.status(),
                        play.guessCount() + 1, play.wrongCount() + 1, play.startedAt(), null);
                repository.updatePlay(updated);
                Map<Integer, Map<Integer, Integer>> counts = repository.cellPickCounts(puzzle.id());
                TodayView view = buildTodayView(puzzle, updated, cells, counts, now);
                return timedGuess(new GuessResultView(false, "CELL_TAKEN", targetCell, null, view), tStart);
            }

            PlayCell newCell = new PlayCell(play.id(), puzzle.id(), targetCell, playerId, now);
            repository.insertPlayCell(newCell);
            cells.add(newCell);
            cells.sort(Comparator.comparingInt(PlayCell::cellIndex));

            boolean completed = cells.size() == 9;
            Play updated = new Play(
                    play.id(),
                    play.puzzleId(),
                    play.accountId(),
                    completed ? PlayStatus.COMPLETED : PlayStatus.IN_PROGRESS,
                    play.guessCount() + 1,
                    play.wrongCount(),
                    play.startedAt(),
                    completed ? now : null
            );
            repository.updatePlay(updated);

            Map<Integer, Map<Integer, Integer>> counts = repository.cellPickCounts(puzzle.id());
            int rarityPct = computeRarityPct(counts.get(targetCell), playerId);
            TodayView view = buildTodayView(puzzle, updated, cells, counts, now);
            return timedGuess(new GuessResultView(true, null, targetCell, rarityPct, view), tStart);
        }

        // Did not match any cell: check whether player is in one of the 3 row clubs on puzzleDate
        Set<Integer> playerClubs = repository.activeClubIdsForPlayerOnDate(playerId, puzzle.puzzleDate());
        boolean inRowClub = puzzle.rows().stream().anyMatch(club -> playerClubs.contains(club.id()));
        String reason = inRowClub ? "NATIONALITY_MISMATCH" : "NOT_IN_CLUBS";

        Play updated = new Play(play.id(), play.puzzleId(), play.accountId(), play.status(),
                play.guessCount() + 1, play.wrongCount() + 1, play.startedAt(), null);
        repository.updatePlay(updated);
        Map<Integer, Map<Integer, Integer>> counts = repository.cellPickCounts(puzzle.id());
        TodayView view = buildTodayView(puzzle, updated, cells, counts, now);
        return timedGuess(new GuessResultView(false, reason, null, null, view), tStart);
    }

    @Transactional
    public TodayView giveUp(long accountId) {
        Instant now = clock.instant();
        LocalDate today = today(now);
        Puzzle puzzle = ensureDailyPuzzle(today, now);
        Play play = findOrCreatePlay(puzzle.id(), accountId, now);
        if (play.status() == PlayStatus.COMPLETED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "PLAY_ALREADY_FINISHED");
        }
        Play updated = play;
        if (play.status() == PlayStatus.IN_PROGRESS) {
            updated = new Play(play.id(), play.puzzleId(), play.accountId(), PlayStatus.GAVE_UP,
                    play.guessCount(), play.wrongCount(), play.startedAt(), now);
            repository.updatePlay(updated);
        }
        List<PlayCell> cells = repository.findPlayCells(updated.id());
        Map<Integer, Map<Integer, Integer>> counts = repository.cellPickCounts(puzzle.id());
        return buildTodayView(puzzle, updated, cells, counts, now);
    }

    @Transactional(readOnly = true)
    public StatsView stats(long accountId) {
        List<Play> finished = repository.findFinishedPlaysForAccount(accountId);
        int gamesPlayed = finished.size();
        int completedGames = 0;
        int perfectGames = 0;
        Integer bestRarity = null;

        for (Play play : finished) {
            if (play.status() == PlayStatus.COMPLETED) {
                completedGames++;
                if (play.wrongCount() == 0) {
                    perfectGames++;
                }
            }
            List<PlayCell> cells = repository.findPlayCells(play.id());
            Map<Integer, Map<Integer, Integer>> counts = repository.cellPickCounts(play.puzzleId());
            int score = computeRarityScore(cells, counts);
            if (bestRarity == null || score < bestRarity) {
                bestRarity = score;
            }
        }
        return new StatsView(gamesPlayed, completedGames, perfectGames, bestRarity);
    }

    public Puzzle ensureDailyPuzzle(LocalDate puzzleDate, Instant now) {
        Puzzle cached = puzzleCache.get(puzzleDate);
        if (cached != null) return cached;

        Object lock = creationLocks.computeIfAbsent(puzzleDate, ignored -> new Object());
        synchronized (lock) {
            cached = puzzleCache.get(puzzleDate);
            if (cached != null) return cached;

            Puzzle existing = repository.findPuzzleByDate(puzzleDate).orElse(null);
            if (existing != null) {
                cachePuzzle(existing);
                return existing;
            }

            var clubs = repository.loadSeasonClubs();
            var candidates = repository.loadCandidatesOnDate(puzzleDate);
            var recent = repository.recentSignatures(puzzleDate, LOOKBACK_DAYS);
            Set<Integer> yesterdayClubs = new HashSet<>();
            Set<String> yesterdayCols = new HashSet<>();
            repository.findPuzzleByDate(puzzleDate.minusDays(1)).ifPresent(prev -> {
                prev.rows().forEach(c -> yesterdayClubs.add(c.id()));
                prev.cols().forEach(c -> yesterdayCols.add(c.key()));
            });
            var generated = GridPuzzleGenerator.generate(
                            puzzleDate, clubs, candidates, recent, yesterdayClubs, yesterdayCols)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "INSUFFICIENT_DATA"));

            int puzzleNumber = repository.nextPuzzleNumber();
            Puzzle created = new Puzzle(
                    UUID.randomUUID().toString(),
                    puzzleDate,
                    puzzleNumber,
                    generated.rows(),
                    generated.cols(),
                    generated.comboSignature(),
                    generated.cellAnswers(),
                    now
            );
            try {
                requiresNewTx.executeWithoutResult(status -> repository.insertPuzzle(created));
                cachePuzzle(created);
                return created;
            } catch (DataIntegrityViolationException race) {
                Puzzle winner = repository.findPuzzleByDate(puzzleDate)
                        .orElseThrow(() -> race);
                cachePuzzle(winner);
                return winner;
            }
        }
    }

    private Play findOrCreatePlay(String puzzleId, long accountId, Instant now) {
        Play existing = repository.findPlay(puzzleId, accountId).orElse(null);
        if (existing != null) return existing;
        Play created = new Play(UUID.randomUUID().toString(), puzzleId, accountId,
                PlayStatus.IN_PROGRESS, 0, 0, now, null);
        try {
            repository.insertPlay(created);
            return created;
        } catch (DataIntegrityViolationException race) {
            return repository.findPlay(puzzleId, accountId).orElseThrow(() -> race);
        }
    }

    private TodayView buildTodayView(Puzzle puzzle, Play play, List<PlayCell> cells,
                                     Map<Integer, Map<Integer, Integer>> counts, Instant now) {
        boolean finished = play.status() != PlayStatus.IN_PROGRESS;
        Set<Integer> neededPlayerIds = new HashSet<>();
        for (PlayCell c : cells) {
            neededPlayerIds.add(c.playerId());
        }
        if (finished) {
            for (Set<Integer> ans : puzzle.cellAnswers()) {
                neededPlayerIds.addAll(ans);
            }
        }
        Map<Integer, PlayerSummary> playersById = repository.loadPlayerSummaries(neededPlayerIds, puzzle.puzzleDate());

        List<FilledCellView> filledViews = new ArrayList<>(cells.size());
        for (PlayCell cell : cells) {
            PlayerSummary ps = playersById.get(cell.playerId());
            int rarityPct = computeRarityPct(counts.get(cell.cellIndex()), cell.playerId());
            filledViews.add(new FilledCellView(
                    cell.cellIndex(),
                    cell.playerId(),
                    ps == null ? ("#" + cell.playerId()) : ps.name(),
                    ps == null ? null : ps.shirtNumber(),
                    ps == null ? null : ps.nationality(),
                    rarityPct
            ));
        }

        Integer rarityScore = null;
        RarestPickView rarestPick = null;
        List<CellSummaryView> cellSummaries = null;

        if (finished) {
            rarityScore = computeRarityScore(cells, counts);
            rarestPick = filledViews.stream()
                    .min(Comparator.comparingInt(FilledCellView::rarityPct)
                            .thenComparingInt(FilledCellView::cellIndex))
                    .map(f -> new RarestPickView(f.cellIndex(), f.playerId(), f.name(), f.rarityPct()))
                    .orElse(null);
            cellSummaries = new ArrayList<>(9);
            for (int i = 0; i < 9; i++) {
                Set<Integer> validIds = puzzle.cellAnswers().get(i);
                SamplePlayerView sample = pickSamplePlayer(validIds, counts.get(i), playersById);
                cellSummaries.add(new CellSummaryView(i, validIds.size(), sample));
            }
        }

        return new TodayView(
                puzzle.puzzleNumber(),
                puzzle.puzzleDate(),
                nextDay(puzzle.puzzleDate()),
                now,
                puzzle.rows(),
                puzzle.cols(),
                play.status(),
                play.guessCount(),
                play.wrongCount(),
                List.copyOf(filledViews),
                rarityScore,
                rarestPick,
                cellSummaries == null ? null : List.copyOf(cellSummaries)
        );
    }

    private static SamplePlayerView pickSamplePlayer(Set<Integer> validIds,
                                                     Map<Integer, Integer> pickCounts,
                                                     Map<Integer, PlayerSummary> playersById) {
        if (validIds.isEmpty()) return null;
        Integer chosenId = null;
        int bestCount = 0;
        if (pickCounts != null && !pickCounts.isEmpty()) {
            for (int pid : validIds) {
                int cnt = pickCounts.getOrDefault(pid, 0);
                if (cnt > bestCount || (cnt > 0 && cnt == bestCount && (chosenId == null || pid < chosenId))) {
                    bestCount = cnt;
                    chosenId = pid;
                }
            }
        }
        if (chosenId == null) {
            int bestOvr = Integer.MIN_VALUE;
            for (int pid : validIds) {
                PlayerSummary ps = playersById.get(pid);
                int ovr = (ps != null && ps.fc27Overall() != null) ? ps.fc27Overall() : -1;
                if (ovr > bestOvr || (ovr == bestOvr && (chosenId == null || pid < chosenId))) {
                    bestOvr = ovr;
                    chosenId = pid;
                }
            }
        }
        PlayerSummary ps = playersById.get(chosenId);
        return new SamplePlayerView(
                chosenId,
                ps == null ? ("#" + chosenId) : ps.name(),
                ps == null ? null : ps.shirtNumber(),
                ps == null ? null : ps.nationality(),
                ps == null ? null : ps.fc27Overall()
        );
    }

    static int computeRarityPct(Map<Integer, Integer> cellCounts, int playerId) {
        if (cellCounts == null || cellCounts.isEmpty()) return 100;
        int total = 0;
        for (int cnt : cellCounts.values()) {
            total += cnt;
        }
        if (total <= 0) return 100;
        int mine = cellCounts.getOrDefault(playerId, 0);
        if (mine <= 0) return 1;
        return Math.max(1, (int) Math.round(100.0 * mine / total));
    }

    static int computeRarityScore(List<PlayCell> cells, Map<Integer, Map<Integer, Integer>> counts) {
        int score = (9 - cells.size()) * 100;
        for (PlayCell cell : cells) {
            score += computeRarityPct(counts.get(cell.cellIndex()), cell.playerId());
        }
        return score;
    }

    public void evictCaches() {
        puzzleCache.clear();
        absentPuzzleDate = null;
        absentPuzzleCheckedAt = null;
    }

    private void cachePuzzle(Puzzle puzzle) {
        puzzleCache.put(puzzle.puzzleDate(), puzzle);
        if (puzzle.puzzleDate().equals(absentPuzzleDate)) {
            absentPuzzleDate = null;
            absentPuzzleCheckedAt = null;
        }
    }

    private static TimedGuessResult timedGuess(GuessResultView view, long tStart) {
        String timing = String.format(Locale.ROOT, "total;dur=%.2f", nsToMs(System.nanoTime() - tStart));
        return new TimedGuessResult(view, timing);
    }

    public static LocalDate today(Instant now) {
        return now.atZone(ZONE).toLocalDate();
    }

    public static Instant nextDay(LocalDate date) {
        return date.plusDays(1).atStartOfDay(ZONE).toInstant();
    }

    private static double nsToMs(long nanos) {
        return nanos / 1_000_000.0;
    }

    public static String message(String code) {
        return switch (code) {
            case "SESSION_CHANGED" -> "Phiên đăng nhập đã thay đổi. Vui lòng tải lại trang.";
            case "PLAY_ALREADY_FINISHED" -> "Ván hôm nay đã kết thúc.";
            case "PLAYER_NOT_FOUND" -> "Không tìm thấy cầu thủ.";
            case "INSUFFICIENT_DATA" -> "Chưa đủ dữ liệu cầu thủ để tạo lưới hợp lệ hôm nay.";
            default -> "Thiếu hoặc sai dữ liệu yêu cầu.";
        };
    }
}

