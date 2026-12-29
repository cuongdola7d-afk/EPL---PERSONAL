package com.premierhub.fantasy;

import com.premierhub.accounts.Account;
import com.premierhub.accounts.AccountRepository;
import com.premierhub.accounts.SystemAccount;
import com.premierhub.dbidle.MatchWindowSchedule;
import com.premierhub.dbidle.TestSchedules;
import com.premierhub.dbidle.TestSchedules.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

/** Outside match hours the automation runs once per hourly slot, so a ready round is still handled within the hour. */
class FantasyAutomationIdleGateTest {
    /** Tuesday 17:00 UTC; no match all day. */
    private static final Instant START = Instant.parse("2026-11-24T17:00:30Z");
    private static final Account SYSTEM = new Account(99L, SystemAccount.EMAIL, SystemAccount.DISPLAY_NAME, null,
            "ADMIN", Instant.parse("2026-11-01T00:00:00Z"));

    private final MutableClock clock = new MutableClock(START);
    private final GameweekService gameweekService = mock(GameweekService.class);
    private final GameweekRepository gameweekRepository = mock(GameweekRepository.class);
    private final FantasyResultService resultService = mock(FantasyResultService.class);
    private final AccountRepository accountRepository = mock(AccountRepository.class);
    private final AtomicReference<GameweekService.Overview> overview = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        when(accountRepository.findByEmail(SystemAccount.EMAIL)).thenReturn(java.util.Optional.of(SYSTEM));
        when(gameweekRepository.hasRoster(any(LocalDate.class))).thenReturn(true);
        when(gameweekService.overview()).thenAnswer(call -> overview.get());
    }

    private FantasyAutomation automation(MatchWindowSchedule schedule) {
        return new FantasyAutomation(gameweekService, gameweekRepository, resultService, accountRepository, clock,
                true, false, 10, 60, 600_000L, schedule);
    }

    private GameweekService.Overview overviewWith(GameweekService.View... overrides) {
        List<GameweekService.View> all = new ArrayList<>();
        for (int gw = 1; gw <= 38; gw++) {
            all.add(new GameweekService.View(2026, gw, gw <= 5 ? "REPLAY" : "OFFICIAL",
                    false, null, null, null, null, false, null, false, 0, List.of(), null));
        }
        for (GameweekService.View v : overrides) all.set(v.gameweek() - 1, v);
        return new GameweekService.Overview(clock.instant(), 11, all);
    }

    private GameweekService.View configuredGw(int gw, GameweekService.Status status) {
        Instant now = clock.instant();
        return new GameweekService.View(2026, gw, "OFFICIAL", true, now.minus(Duration.ofDays(3)),
                now.minus(Duration.ofDays(7)), now.minus(Duration.ofDays(3)), null, true, status,
                status == GameweekService.Status.OPEN, 1, List.of(), LocalDate.of(2026, 11, 10));
    }

    private int runs() {
        return (int) mockingDetails(accountRepository).getInvocations().stream()
                .filter(call -> call.getMethod().getName().equals("findByEmail")).count();
    }

    /** Ticks every 30 seconds (the scheduler's pace) until the given time; returns when the action happened. */
    private Instant tickUntil(FantasyAutomation automation, Instant end, AtomicBoolean happened) {
        while (clock.instant().isBefore(end)) {
            clock.advanceSeconds(30);
            automation.scheduledTick();
            if (happened.get()) return clock.instant();
        }
        return null;
    }

    @Test
    void aRoundThatBecomesReadyIsPublishedInTheNextHourlySlot() {
        overview.set(overviewWith(configuredGw(11, GameweekService.Status.AWAITING_RESULTS)));
        when(resultService.readiness(11)).thenReturn(new FantasyResultService.Readiness(
                2026, 11, false, 9, 0, 0, List.of(), List.of()));
        AtomicBoolean published = new AtomicBoolean();
        when(resultService.publish(eq(11), eq(0), eq(99L), anyString(), eq(false))).thenAnswer(call -> {
            published.set(true);
            return new FantasyResultService.Published(2026, 11, 1, 0, clock.instant(), false);
        });
        MatchWindowSchedule noMatches = TestSchedules.withFixtures(clock);
        FantasyAutomation automation = automation(noMatches);

        automation.scheduledTick();
        assertEquals(1, runs(), "once right after startup");

        clock.set(Instant.parse("2026-11-24T17:20:00Z")); // the tenth match is imported
        when(resultService.readiness(11)).thenReturn(new FantasyResultService.Readiness(
                2026, 11, true, 10, 0, 0, List.of(), List.of()));
        Instant at = tickUntil(automation, Instant.parse("2026-11-24T18:10:00Z"), published);
        assertEquals(Instant.parse("2026-11-24T18:00:00Z"), at, "published at the latest by the next slot");
        assertEquals(2, runs(), "nothing read between 17:01 and 18:00");
    }

    @Test
    void theNextRoundIsOpenedInTheNextHourlySlot() {
        overview.set(overviewWith(configuredGw(11, GameweekService.Status.OPEN)));
        AtomicBoolean opened = new AtomicBoolean();
        when(gameweekService.publishDeadline(eq(12), eq(99L), anyString())).thenAnswer(call -> {
            opened.set(true);
            return configuredGw(12, GameweekService.Status.OPEN);
        });
        FantasyAutomation automation = automation(TestSchedules.withFixtures(clock));
        automation.scheduledTick();

        clock.set(Instant.parse("2026-11-24T17:40:00Z")); // GW11 deadline passes
        overview.set(overviewWith(configuredGw(11, GameweekService.Status.LOCKED),
                new GameweekService.View(2026, 12, "OFFICIAL", false, null, null,
                        clock.instant().plus(Duration.ofDays(3)), null, true, null, false, 0, List.of(), null)));
        Instant at = tickUntil(automation, Instant.parse("2026-11-24T18:10:00Z"), opened);
        assertEquals(Instant.parse("2026-11-24T18:00:00Z"), at);
    }

    @Test
    void inAMatchWindowItKeepsTheTenMinutePace() {
        overview.set(overviewWith(configuredGw(11, GameweekService.Status.OPEN)));
        Instant kickoff = Instant.parse("2026-11-24T19:30:00Z");
        FantasyAutomation automation = automation(TestSchedules.withFixtures(clock,
                TestSchedules.scheduled(1, kickoff)));
        automation.scheduledTick(); // startup
        clock.set(kickoff.minusSeconds(30));
        tickUntil(automation, kickoff.plus(Duration.ofMinutes(59)), new AtomicBoolean());
        // 18:50 window opens before the 19:29:30 start of this loop; 19:30, 19:40 .. 20:20 -> 6 runs
        assertEquals(1 + 6, runs());
    }

    @Test
    void withTheGateSwitchedOffItRunsEveryTenMinutesAsBefore() {
        overview.set(overviewWith(configuredGw(11, GameweekService.Status.OPEN)));
        FantasyAutomation automation = automation(MatchWindowSchedule.alwaysOpen());
        automation.scheduledTick();
        assertNull(tickUntil(automation, START.plus(Duration.ofMinutes(30)), new AtomicBoolean()));
        assertEquals(4, runs(), "17:00:30, 17:10:30, 17:20:30, 17:30:30");
    }
}
