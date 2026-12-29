package com.premierhub.fantasy;

import com.premierhub.accounts.Account;
import com.premierhub.accounts.AccountRepository;
import com.premierhub.accounts.SystemAccount;
import com.premierhub.dbidle.MatchWindowSchedule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * Periodically automates official Fantasy GW6-GW38 transitions by invoking the exact existing
 * admin operations ({@link GameweekService#publishDeadline} and {@link FantasyResultService#publish}).
 * Never recalculates published results and never creates accounts automatically.
 */
@Component
public class FantasyAutomation {
    private static final Logger log = LoggerFactory.getLogger(FantasyAutomation.class);
    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter VN_SHIFT_FORMAT = DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(VIETNAM);
    private static final int MIN_OFFICIAL_GW = 6;
    private static final int MAX_OFFICIAL_GW = 38;

    private final GameweekService gameweekService;
    private final GameweekRepository gameweekRepository;
    private final FantasyResultService resultService;
    private final AccountRepository accountRepository;
    private final Clock clock;
    private final boolean enabled;
    private final boolean dryRun;
    private final long backoffInitialMinutes;
    private final long backoffMaxMinutes;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Set<Integer> warnedExpiredDeadlineGws = ConcurrentHashMap.newKeySet();
    private volatile Instant lastFailureAt;
    private volatile int consecutiveFailures;
    private final Duration interval;
    private final MatchWindowSchedule schedule;
    /** Last scheduled run and the hourly slot it ran in (database-idle gate); null until the first run. */
    private volatile Instant lastScheduledRunAt;
    private volatile long runSlot = Long.MIN_VALUE;

    public FantasyAutomation(
            GameweekService gameweekService,
            GameweekRepository gameweekRepository,
            FantasyResultService resultService,
            AccountRepository accountRepository,
            Clock clock,
            boolean enabled,
            boolean dryRun,
            long backoffInitialMinutes,
            long backoffMaxMinutes) {
        this(gameweekService, gameweekRepository, resultService, accountRepository, clock, enabled, dryRun,
                backoffInitialMinutes, backoffMaxMinutes, 0L, MatchWindowSchedule.alwaysOpen());
    }

    /**
     * @param intervalMs least time between two scheduled runs in a match window (the old fixed delay of the job;
     *                   ticks now come every 30 seconds so the hourly slot is never missed)
     */
    @Autowired
    public FantasyAutomation(
            GameweekService gameweekService,
            GameweekRepository gameweekRepository,
            FantasyResultService resultService,
            AccountRepository accountRepository,
            @Qualifier("fantasyGameweekClock") Clock clock,
            @Value("${premierhub.fantasy.automation.enabled:false}") boolean enabled,
            @Value("${premierhub.fantasy.automation.dry-run:true}") boolean dryRun,
            @Value("${premierhub.fantasy.automation.backoff-initial-minutes:10}") long backoffInitialMinutes,
            @Value("${premierhub.fantasy.automation.backoff-max-minutes:60}") long backoffMaxMinutes,
            @Value("${premierhub.fantasy.automation.interval-ms:600000}") long intervalMs,
            MatchWindowSchedule schedule) {
        this.interval = Duration.ofMillis(Math.max(0L, intervalMs));
        this.schedule = schedule;
        this.gameweekService = gameweekService;
        this.gameweekRepository = gameweekRepository;
        this.resultService = resultService;
        this.accountRepository = accountRepository;
        this.clock = clock;
        this.enabled = enabled;
        this.dryRun = dryRun;
        this.backoffInitialMinutes = Math.max(1L, backoffInitialMinutes);
        this.backoffMaxMinutes = Math.max(this.backoffInitialMinutes, backoffMaxMinutes);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isDryRun() {
        return dryRun;
    }

    @Scheduled(
            fixedDelayString = "${premierhub.fantasy.automation.tick-interval-ms:30000}",
            initialDelayString = "${premierhub.fantasy.automation.initial-delay-ms:45000}"
    )
    public void scheduledTick() {
        if (!enabled || !scheduledRunDue(clock.instant())) {
            return;
        }
        runIfDue();
    }

    /**
     * Once after startup; then in a match window at most once per interval (10 minutes, as before), and outside
     * match hours once per hourly slot (database-idle gate). With the gate off: once per interval. Reads memory only.
     */
    boolean scheduledRunDue(Instant now) {
        boolean first = lastScheduledRunAt == null;
        boolean intervalPassed = first || !now.isBefore(lastScheduledRunAt.plus(interval));
        if (!first) {
            if (!schedule.enabled() || schedule.inMatchWindow(now)) {
                if (!intervalPassed) return false;
            } else if (!schedule.inHourlySlot(now) || runSlot == MatchWindowSchedule.slotOf(now)) {
                return false;
            }
        }
        lastScheduledRunAt = now;
        if (schedule.inHourlySlot(now)) runSlot = MatchWindowSchedule.slotOf(now);
        return true;
    }

    public RunReport runIfDue() {
        if (!enabled) {
            return RunReport.skipped(Outcome.DISABLED);
        }
        if (!running.compareAndSet(false, true)) {
            log.debug("Fantasy automation skipped: previous run is still in progress");
            return RunReport.skipped(Outcome.SKIPPED_RUNNING);
        }
        try {
            Instant now = clock.instant();
            if (consecutiveFailures > 0 && lastFailureAt != null) {
                Duration backoff = backoffDuration(consecutiveFailures);
                if (now.isBefore(lastFailureAt.plus(backoff))) {
                    return RunReport.skipped(Outcome.BACKOFF);
                }
            }

            Optional<Account> systemAccount = accountRepository.findByEmail(SystemAccount.EMAIL);
            if (systemAccount.isEmpty() || !"ADMIN".equals(systemAccount.get().role())) {
                log.error("Fantasy automation aborted: system account '{}' (ADMIN) not found in accounts table; "
                        + "apply migration before enabling automation", SystemAccount.EMAIL);
                return RunReport.skipped(Outcome.MISSING_SYSTEM_ACCOUNT);
            }
            long systemId = systemAccount.get().id();

            List<Integer> opened = new ArrayList<>();
            List<Integer> published = new ArrayList<>();
            List<Integer> shifted = new ArrayList<>();
            try {
                tryAutoShiftOpenGameweeks(systemId, shifted);
                tryAutoOpenNextGameweek(systemId, opened);
                tryAutoPublishReadyGameweeks(systemId, published);
                consecutiveFailures = 0;
                lastFailureAt = null;
                return new RunReport(dryRun ? Outcome.DRY_RUN : Outcome.COMPLETED,
                        List.copyOf(opened), List.copyOf(published), List.copyOf(shifted));
            } catch (Exception ex) {
                recordFailure(now, ex);
                return RunReport.skipped(Outcome.FAILED);
            }
        } finally {
            running.set(false);
        }
    }

    private void tryAutoShiftOpenGameweeks(long systemId, List<Integer> shifted) {
        GameweekService.Overview overview = gameweekService.overview();
        Instant now = overview.serverTimeUtc();
        List<GameweekService.View> openRounds = overview.gameweeks().stream()
                .filter(v -> v.gameweek() >= MIN_OFFICIAL_GW && v.gameweek() <= MAX_OFFICIAL_GW)
                .filter(v -> v.configured() && v.status() == GameweekService.Status.OPEN)
                .toList();
        if (openRounds.isEmpty()) {
            return;
        }

        Map<Integer, List<GameweekRepository.Fixture>> fixturesByGw = gameweekRepository.fixtures().stream()
                .collect(Collectors.groupingBy(GameweekRepository.Fixture::gameweek));

        for (GameweekService.View view : openRounds) {
            int gw = view.gameweek();
            Optional<GameweekRepository.Configuration> savedOpt = gameweekRepository.find(gw);
            if (savedOpt.isEmpty()) {
                continue;
            }
            GameweekRepository.Configuration saved = savedOpt.get();
            if (!"OPEN".equals(saved.workflowStatus()) || !now.isBefore(saved.deadlineUtc())) {
                continue;
            }

            List<GameweekRepository.Fixture> gwFixtures = fixturesByGw.getOrDefault(gw, List.of());
            GameweekRepository.Fixture currentFirst = GameweekService.earliestScheduledFixture(gwFixtures);
            if (currentFirst == null || currentFirst.kickoffUtc() == null) {
                continue;
            }

            // Only act when the earliest fixture or its kickoff actually changed; never overwrite
            // manual admin adjustments while the first fixture remains unchanged.
            if (currentFirst.id() == saved.firstFixtureId()
                    && currentFirst.kickoffUtc().equals(saved.firstKickoffUtc())) {
                continue;
            }

            Instant candidateDeadline = GameweekService.calculateDeadline(currentFirst.kickoffUtc());
            boolean lockedImmediately = !candidateDeadline.isAfter(now);
            Instant newDeadline;
            if (lockedImmediately) {
                // Lock immediately at now, and never place deadline after the first kickoff.
                newDeadline = currentFirst.kickoffUtc().isBefore(now) ? currentFirst.kickoffUtc() : now;
            } else {
                newDeadline = candidateDeadline;
            }

            String reason = buildAutoShiftReason(currentFirst, saved.firstKickoffUtc(), lockedImmediately);
            if (dryRun) {
                if (lockedImmediately) {
                    log.warn("Fantasy automation [dry-run]: Sẽ dời deadline GW{} và khóa ngay "
                                    + "(deadline mới {} đã qua, đặt {}, trận đầu={} #{}, lý do='{}')",
                            gw, candidateDeadline, newDeadline,
                            currentFirst.homeClub() + " – " + currentFirst.awayClub(), currentFirst.id(), reason);
                } else {
                    log.info("Fantasy automation [dry-run]: Sẽ dời deadline GW{} ({} → {}, trận đầu={} #{}, lý do='{}')",
                            gw, saved.deadlineUtc(), newDeadline,
                            currentFirst.homeClub() + " – " + currentFirst.awayClub(), currentFirst.id(), reason);
                }
                shifted.add(gw);
                continue;
            }

            Optional<GameweekRepository.AutoShiftResult> updated = gameweekRepository.shiftDeadlineForFirstFixture(
                    gw, currentFirst, newDeadline, now, systemId, reason);
            if (updated.isPresent()) {
                GameweekRepository.AutoShiftResult res = updated.get();
                if (lockedImmediately) {
                    log.warn("Fantasy automation: trận đầu GW{} đưa sớm lên khiến deadline mới ({}) đã qua; "
                                    + "đã khóa ngay tại {} (rev={}, lý do='{}')",
                            gw, candidateDeadline, res.newDeadlineUtc(), res.revision(), reason);
                } else {
                    log.info("Fantasy automation: Đã dời deadline GW{} ({} → {}, rev={}, lý do='{}')",
                            gw, res.oldDeadlineUtc(), res.newDeadlineUtc(), res.revision(), reason);
                }
                shifted.add(gw);
            }
        }
    }

    static String buildAutoShiftReason(GameweekRepository.Fixture currentFirst, Instant oldFirstKickoff,
                                       boolean lockedImmediately) {
        String matchName = currentFirst.homeClub() + " – " + currentFirst.awayClub();
        String oldVn = oldFirstKickoff == null ? "?" : VN_SHIFT_FORMAT.format(oldFirstKickoff);
        String newVn = VN_SHIFT_FORMAT.format(currentFirst.kickoffUtc());
        String base = "Tự động dời theo giờ trận đầu: " + matchName + " " + oldVn + " → " + newVn;
        if (lockedImmediately) {
            base += " (đã quá hạn mới, khóa ngay)";
        }
        return base.length() <= 500 ? base : base.substring(0, 500);
    }

    private void tryAutoOpenNextGameweek(long systemId, List<Integer> opened) {
        GameweekService.Overview overview = gameweekService.overview();
        Instant now = overview.serverTimeUtc();
        List<GameweekService.View> official = overview.gameweeks().stream()
                .filter(v -> v.gameweek() >= MIN_OFFICIAL_GW && v.gameweek() <= MAX_OFFICIAL_GW)
                .toList();

        boolean anyOpen = official.stream()
                .anyMatch(v -> v.configured() && v.status() == GameweekService.Status.OPEN);
        if (anyOpen) {
            log.debug("Fantasy automation: skipping auto-open because an official gameweek is already OPEN");
            return;
        }

        // Find the latest configured official GW whose effective status is not OPEN (LOCKED / AWAITING_RESULTS / PUBLISHED).
        GameweekService.View latestClosed = null;
        for (GameweekService.View view : official) {
            if (view.configured() && view.status() != null && view.status() != GameweekService.Status.OPEN) {
                latestClosed = view;
            }
        }
        if (latestClosed == null) {
            log.debug("Fantasy automation: no closed official gameweek found to trigger next GW open");
            return;
        }
        int nextGw = latestClosed.gameweek() + 1;
        if (nextGw > MAX_OFFICIAL_GW) {
            return;
        }
        GameweekService.View next = overview.gameweeks().get(nextGw - 1);
        if (next.configured()) {
            return;
        }

        if (!next.scheduleComplete() || next.candidateDeadlineUtc() == null) {
            log.warn("Fantasy automation: chưa thể mở GW{} — chưa đủ 10 trận có giờ đá UTC", nextGw);
            return;
        }
        if (!now.isBefore(next.candidateDeadlineUtc())) {
            if (warnedExpiredDeadlineGws.add(nextGw)) {
                log.warn("Fantasy automation: chưa thể mở GW{} — deadline dự kiến ({}) đã qua",
                        nextGw, next.candidateDeadlineUtc());
            }
            return;
        }
        LocalDate rosterAsOf = now.atZone(VIETNAM).toLocalDate();
        if (!gameweekRepository.hasRoster(rosterAsOf)) {
            log.warn("Fantasy automation: chưa thể mở GW{} — chưa có dữ liệu đội hình (roster) tại ngày {}",
                    nextGw, rosterAsOf);
            return;
        }

        String reason = "Tự động mở khi GW" + latestClosed.gameweek() + " khóa";
        if (dryRun) {
            log.info("Fantasy automation [dry-run]: Sẽ mở GW{} (deadlineUtc={}, rosterAsOf={}, lý do='{}')",
                    nextGw, next.candidateDeadlineUtc(), rosterAsOf, reason);
            opened.add(nextGw);
            return;
        }

        try {
            GameweekService.View created = gameweekService.publishDeadline(nextGw, systemId, reason);
            log.info("Fantasy automation: Đã mở GW{} (deadlineUtc={}, rosterAsOf={})",
                    created.gameweek(), created.deadlineUtc(), created.rosterAsOf());
            opened.add(nextGw);
        } catch (ResponseStatusException conflict) {
            log.warn("Fantasy automation: bỏ qua mở GW{} ({})", nextGw, conflict.getReason());
        }
    }

    private void tryAutoPublishReadyGameweeks(long systemId, List<Integer> published) {
        GameweekService.Overview overview = gameweekService.overview();
        for (GameweekService.View view : overview.gameweeks()) {
            int gw = view.gameweek();
            if (gw < MIN_OFFICIAL_GW || gw > MAX_OFFICIAL_GW) {
                continue;
            }
            if (!view.configured() || view.status() != GameweekService.Status.AWAITING_RESULTS) {
                continue;
            }
            FantasyResultService.Readiness readiness = resultService.readiness(gw);
            if (!readiness.ready()) {
                log.debug("Fantasy automation: GW{} chưa sẵn sàng công bố ({} blocker)",
                        gw, readiness.issues().size());
                continue;
            }
            // Never trigger recalculate automatically.
            if (readiness.currentVersion() != 0) {
                log.debug("Fantasy automation: GW{} đã có phiên bản kết quả v{}, không tự tái tính",
                        gw, readiness.currentVersion());
                continue;
            }

            String reason = "Tự động công bố khi đủ 10/10 trận";
            if (dryRun) {
                log.info("Fantasy automation [dry-run]: Sẽ công bố GW{} (fixtures={}, participants={}, lý do='{}')",
                        gw, readiness.fixtures(), readiness.participants(), reason);
                published.add(gw);
                continue;
            }

            try {
                FantasyResultService.Published result = resultService.publish(
                        gw, readiness.currentVersion(), systemId, reason, false);
                log.info("Fantasy automation: Đã công bố GW{} v{} (participants={}, unchanged={})",
                        result.gameweek(), result.version(), result.participants(), result.unchanged());
                published.add(gw);
            } catch (FantasyResultService.NotReady notReady) {
                log.debug("Fantasy automation: GW{} không còn sẵn sàng lúc công bố ({} blocker)",
                        gw, notReady.readiness().issues().size());
            } catch (ResponseStatusException conflict) {
                log.warn("Fantasy automation: bỏ qua công bố GW{} ({})", gw, conflict.getReason());
            }
        }
    }

    Duration backoffDuration(int failures) {
        if (failures <= 0) {
            return Duration.ZERO;
        }
        int shift = Math.min(failures - 1, 10);
        long minutes = backoffInitialMinutes * (1L << shift);
        return Duration.ofMinutes(Math.min(backoffMaxMinutes, minutes));
    }

    int consecutiveFailures() {
        return consecutiveFailures;
    }

    private void recordFailure(Instant failedAt, Exception ex) {
        int failures = ++consecutiveFailures;
        lastFailureAt = failedAt;
        Duration backoff = backoffDuration(failures);
        log.warn("Fantasy automation failed (attempt={}, backoffMinutes={}): {}",
                failures, backoff.toMinutes(), ex.getMessage());
    }

    public enum Outcome {
        DISABLED,
        SKIPPED_RUNNING,
        BACKOFF,
        MISSING_SYSTEM_ACCOUNT,
        DRY_RUN,
        COMPLETED,
        FAILED
    }

    public record RunReport(Outcome outcome, List<Integer> openedGameweeks, List<Integer> publishedGameweeks,
                            List<Integer> shiftedGameweeks) {
        static RunReport skipped(Outcome outcome) {
            return new RunReport(outcome, List.of(), List.of(), List.of());
        }
    }

    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(name = "premierhub.fantasy.automation.enabled", havingValue = "true")
    static class SchedulingConfiguration {
    }
}
