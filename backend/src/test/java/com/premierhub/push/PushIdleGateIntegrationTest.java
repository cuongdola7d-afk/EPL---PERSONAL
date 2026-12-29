package com.premierhub.push;

import com.premierhub.dbidle.MatchWindowSchedule;
import com.premierhub.push.FakePushServer.Behaviour;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The database-idle gate of the push jobs: the sender reads the queue only when there is a reason (a signal after
 * commit, a retry that is due, startup, the safety net), and the detector reads only in a match window.
 */
class PushIdleGateIntegrationTest extends PushIntegrationSupport {
    /** 10:10 UTC: outside the hourly slot and 70 minutes before the first window (MATCH at 12:00 opens 11:20). */
    private static final Instant QUIET = Instant.parse("2026-12-26T10:10:00Z");

    @Autowired PushSettings settings;
    @Autowired PushEndpointPolicy policy;
    @Autowired PushTransport transport;
    @Autowired TransactionTemplate transactions;
    @Autowired PushQueueSignal queue;
    @Autowired PushEvents events;
    @Autowired MatchWindowSchedule schedule;

    private PushRepository spied;

    @BeforeEach
    void freshQueue() {
        schedule.reload(); // the fixtures of this test
        queue.take();      // a signal left by an earlier test
        spied = spy(new PushRepository(jdbc));
        at(QUIET);
    }

    private PushSender freshSender(MatchWindowSchedule gate) {
        return new PushSender(settings, spied, policy, transport, transactions, clock, queue, gate);
    }

    private long claims() {
        return mockingDetails(spied).getInvocations().stream()
                .filter(call -> call.getMethod().getName().equals("claim")).count();
    }

    /** Ticks every 2 seconds, as the push-sender thread does, for the given number of seconds. */
    private void tickFor(PushSender sender, int seconds) {
        for (int s = 0; s < seconds; s += 2) {
            at(now().plusSeconds(2));
            sender.scheduledTick();
        }
    }

    private void createTest(long deviceId) {
        transactions.executeWithoutResult(status -> events.createTest(deviceId, now()));
    }

    @Test
    void outsideMatchHoursTheQueueIsReadOnceAtStartupThenLeftAlone() {
        PushSender sender = freshSender(schedule);
        sender.scheduledTick();
        assertEquals(2, claims() + mockingDetails(spied).getInvocations().stream()
                .filter(call -> call.getMethod().getName().equals("nextAttemptAt")).count(),
                "startup: one claim, then the next retry time");
        tickFor(sender, 40 * 60); // 10:10 -> 10:50, no slot, no window
        assertEquals(1, claims(), "no reason to read: TiDB can sleep");
    }

    @Test
    void aTestNotificationOutsideMatchHoursIsSentOnTheNextTick() {
        long fan = device("fan", server.endpoint("fan"));
        PushSender sender = freshSender(schedule);
        sender.scheduledTick();
        tickFor(sender, 120);
        long before = claims();

        createTest(fan);
        assertTrue(queue.pending(), "raised after commit");
        tickFor(sender, 2);
        assertEquals(1, server.hits("fan"), "sent within 2 seconds of the commit");
        assertEquals(before + 2, claims(), "one claim that sends, one that finds the queue empty");
    }

    @Test
    void aNewMatchEventIsSentWithinTwoSecondsOfItsCommit() {
        long fan = device("fan", server.endpoint("fan"));
        follow(fan, HOME);
        PushSender sender = freshSender(schedule);
        at(KICKOFF.plus(Duration.ofMinutes(24)));
        sender.scheduledTick(); // startup
        detect(live(0, 0, 1));
        at(now().plusSeconds(30));
        detect(live(1, 0, 24));
        assertTrue(queue.pending());
        tickFor(sender, 2);
        assertEquals(1, server.hits("fan"));
    }

    @Test
    void aRolledBackEventRaisesNoSignal() {
        long fan = device("fan", server.endpoint("fan"));
        transactions.executeWithoutResult(status -> {
            events.createTest(fan, now());
            status.setRollbackOnly();
        });
        assertFalse(queue.pending(), "the signal is raised only after commit");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM push_deliveries", Integer.class));
    }

    @Test
    void aFailedDeliveryIsRetriedExactlyWhenItIsDue() {
        long fan = device("fan", server.endpoint("fan"));
        PushSender sender = freshSender(schedule);
        sender.scheduledTick();
        server.behave("fan", Behaviour.status(500));
        createTest(fan);
        tickFor(sender, 2); // sent, 500, retry in 10 seconds
        assertEquals(1, server.hits("fan"));
        server.behave("fan", Behaviour.status(201));
        long afterFailure = claims();

        tickFor(sender, 8); // +4 .. +10 seconds after the attempt at +2
        assertEquals(afterFailure, claims(), "nothing due before the retry time");
        tickFor(sender, 2);
        assertEquals(2, server.hits("fan"), "retried 10 seconds after the 500");
        assertEquals("SENT", deliveryStatus(fan));
    }

    @Test
    void aRestartPicksUpWorkLeftInTheQueue() {
        long fan = device("fan", server.endpoint("fan"));
        createTest(fan); // created while no sender ran (or before a deploy)
        queue.take();    // the signal belonged to the old instance
        PushSender restarted = freshSender(schedule);
        restarted.scheduledTick();
        assertEquals(1, server.hits("fan"));
    }

    @Test
    void aSignalRaisedWhileTheQueueIsBeingClaimedIsNotLost() {
        long fan = device("fan", server.endpoint("fan"));
        PushSender sender = freshSender(schedule);
        sender.scheduledTick();
        tickFor(sender, 60);
        AtomicBoolean first = new AtomicBoolean(true);
        doAnswer(call -> {
            Object claimed = call.callRealMethod();
            if (first.getAndSet(false)) {
                createTest(fan); // committed by another thread right after this claim read the queue
            }
            return claimed;
        }).when(spied).claim(anyString(), any(), any(), anyInt());
        queue.raise(); // something else to do, so the tick claims
        tickFor(sender, 2);
        assertEquals(0, server.hits("fan"), "the claim ran before the delivery existed");
        tickFor(sender, 2);
        assertEquals(1, server.hits("fan"), "picked up on the very next tick");
    }

    @Test
    void aDatabaseFailureKeepsTheWorkAndBacksOffFromTenSeconds() {
        long fan = device("fan", server.endpoint("fan"));
        PushSender sender = freshSender(schedule);
        sender.scheduledTick();
        createTest(fan);
        AtomicBoolean down = new AtomicBoolean(true);
        doAnswer(call -> {
            if (down.get()) throw new DataAccessResourceFailureException("TiDB is waking up");
            return call.callRealMethod();
        }).when(spied).claim(anyString(), any(), any(), anyInt());
        long before = claims();
        tickFor(sender, 2);
        assertEquals(before + 1, claims(), "first try");
        tickFor(sender, 8);
        assertEquals(before + 1, claims(), "waits 10 seconds");
        tickFor(sender, 2);
        assertEquals(before + 2, claims(), "second try after 10 seconds");
        tickFor(sender, 18);
        assertEquals(before + 2, claims(), "then 20 seconds");
        down.set(false);
        tickFor(sender, 2);
        assertEquals(1, server.hits("fan"), "the work was kept");
    }

    @Test
    void inAMatchWindowTheSafetyNetReadsOncePerMinute() {
        PushSender sender = freshSender(schedule);
        at(KICKOFF.plus(Duration.ofMinutes(10)).minusSeconds(2));
        tickFor(sender, 2); // startup
        long before = claims();
        tickFor(sender, 600);
        assertEquals(before + 10, claims(), "once a minute for ten minutes");
    }

    @Test
    void theHourlySlotReadsOnce() {
        PushSender sender = freshSender(schedule);
        sender.scheduledTick();
        at(Instant.parse("2026-12-26T10:59:58Z"));
        long before = claims();
        tickFor(sender, 4 * 60); // 11:00 .. 11:03:58
        assertEquals(before + 1, claims());
    }

    @Test
    void withTheGateSwitchedOffEveryTickReadsTheQueueAsBefore() {
        PushSender sender = freshSender(new MatchWindowSchedule(jdbc, clock, false));
        tickFor(sender, 20);
        assertEquals(10, claims());
    }

    @Test
    void theDetectorReadsMatchesOnlyInAMatchWindow() {
        PushMatchSource source = mock(PushMatchSource.class);
        when(source.snapshots(any())).thenReturn(List.of());
        PushEventDetector gated = new PushEventDetector(settings, spied, events, source, ratings, transactions, clock,
                schedule);
        at(KICKOFF.minus(Duration.ofMinutes(41)));
        gated.scheduledTick();
        verify(source, never()).snapshots(any());
        at(KICKOFF.minus(Duration.ofMinutes(39))); // "Sắp đá" goes out 30 minutes before
        gated.scheduledTick();
        verify(source, times(1)).snapshots(any());
        at(KICKOFF.plus(Duration.ofMinutes(209))); // full time + the 15 minute wait for "Hết trận"
        gated.scheduledTick();
        verify(source, times(2)).snapshots(any());
    }

    @Test
    void startedMidMatchTheDetectorWorksAtOnce() {
        MatchWindowSchedule startedNow = new MatchWindowSchedule(jdbc, clock, true);
        startedNow.afterSingletonsInstantiated(); // the schedule is loaded before any job runs
        PushMatchSource source = mock(PushMatchSource.class);
        when(source.snapshots(any())).thenReturn(List.of());
        PushEventDetector detectorAfterDeploy = new PushEventDetector(settings, spied, events, source, ratings,
                transactions, clock, startedNow);
        at(KICKOFF.plus(Duration.ofMinutes(55)));
        detectorAfterDeploy.scheduledTick();
        verify(source, times(1)).snapshots(any());
    }
}
