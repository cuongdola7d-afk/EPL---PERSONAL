package com.premierhub.push;

import com.premierhub.dbidle.MatchWindowSchedule;
import com.premierhub.push.PushRepository.Claimed;
import com.premierhub.push.PushRepository.Outcome;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Sends queued deliveries. Each round leases a batch with short auto-commit statements, then sends with
 * bounded concurrency while holding no database connection, then records all outcomes in one short
 * transaction. A crash leaves rows in SENDING; they become due again when their lease expires.
 *
 * <p>Known limit: if the process dies after the push service accepted a message but before the outcome is
 * recorded, that message is sent again after the lease. The browser shows it in the same slot (same
 * {@code tag}), so the duplicate replaces the first notification instead of stacking.
 */
@Component
public class PushSender {
    private static final Logger log = LoggerFactory.getLogger(PushSender.class);
    static final int MAX_ATTEMPTS = 5;
    static final Duration BACKOFF_BASE = Duration.ofSeconds(10);
    private static final Duration MAX_RETRY_AFTER = Duration.ofHours(1);
    /** Safety-net read of the queue during a match window. */
    static final Duration SAFETY_CHECK = Duration.ofSeconds(60);
    private static final Duration MAX_FAILURE_BACKOFF = Duration.ofMinutes(5);

    private final PushSettings settings;
    private final PushRepository repository;
    private final PushEndpointPolicy policy;
    private final PushTransport transport;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final VapidSigner vapid;
    private final Duration lease;
    private final PushQueueSignal queue;
    private final MatchWindowSchedule schedule;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile ExecutorService pool;

    // When to read the queue (see scheduledTick); only the push-sender thread touches these.
    private boolean startupPending = true;
    private Instant nextAttemptAt;
    private Instant lastSafetyCheckAt;
    private long checkedSlot = Long.MIN_VALUE;
    private Instant failureRetryAt;
    private int failures;
    /** Set by round() when the database could not be read, so the tick backs off instead of retrying every 2 s. */
    private volatile boolean lastReadFailed;

    public PushSender(PushSettings settings, PushRepository repository, PushEndpointPolicy policy, PushTransport transport,
                      TransactionTemplate transactions, @Qualifier("pushClock") Clock clock, PushQueueSignal queue,
                      MatchWindowSchedule schedule) {
        this.settings = settings;
        this.repository = repository;
        this.policy = policy;
        this.transport = transport;
        this.transactions = transactions;
        this.clock = clock;
        this.queue = queue;
        this.schedule = schedule;
        this.vapid = settings.enabled()
                ? new VapidSigner(settings.vapidPrivate(), settings.vapidPublicBytes(), settings.vapidSubject(), clock)
                : null;
        int rounds = (settings.claimBatch() + settings.sendConcurrency() - 1) / settings.sendConcurrency();
        // Longer than the slowest possible round, so a live sender never loses its lease to another instance.
        this.lease = settings.requestTimeout().multipliedBy(rounds).plusSeconds(30);
    }

    /**
     * Run every 2 seconds by {@link PushScheduling} on the push-sender thread, not by {@code @Scheduled}. With the
     * database-idle gate on it reads the queue only when there is something to do:
     * <ul>
     *   <li>the in-memory signal raised after an event or a test notification was committed;</li>
     *   <li>the earliest retry (or lease end) read after the queue was last emptied;</li>
     *   <li>once after startup, to take over what the previous process left;</li>
     *   <li>as a safety net: every 60 seconds in a match window and once per hourly slot (deliveries left by
     *       another instance during a deploy).</li>
     * </ul>
     * The signal is cleared before the queue is read, so one raised meanwhile is kept for the next tick. When the
     * database cannot be read, the work is kept and retried after 10 seconds, then longer.
     */
    public void scheduledTick() {
        if (!settings.enabled()) return;
        try {
            if (!schedule.enabled()) {
                drain(Duration.ofSeconds(50)); // gate off: read the queue on every tick, as before
                return;
            }
            Instant now = clock.instant();
            if (failureRetryAt != null && now.isBefore(failureRetryAt)) return;
            boolean signalled = queue.take();
            boolean due = signalled || startupPending || failureRetryAt != null
                    || (nextAttemptAt != null && !now.isBefore(nextAttemptAt));
            if (!due && schedule.inMatchWindow(now)
                    && (lastSafetyCheckAt == null || !now.isBefore(lastSafetyCheckAt.plus(SAFETY_CHECK)))) {
                due = true;
            }
            if (!due && schedule.inHourlySlot(now) && checkedSlot != MatchWindowSchedule.slotOf(now)) {
                due = true;
            }
            if (!due) return;
            if (schedule.inHourlySlot(now)) checkedSlot = MatchWindowSchedule.slotOf(now);
            lastSafetyCheckAt = now;
            startupPending = false;
            nextAttemptAt = null;

            Drained drained = drainRounds(Duration.ofSeconds(50));
            if (drained.readFailed()) {
                backOff(now);
                return;
            }
            if (!drained.emptied()) {
                queue.raise(); // time budget used up with work left: carry on next tick
            } else {
                try {
                    nextAttemptAt = repository.nextAttemptAt().orElse(null);
                } catch (DataAccessException failure) {
                    log.warn("Push queue check failed: {}", failure.getClass().getSimpleName());
                    backOff(now);
                    return;
                }
            }
            failures = 0;
            failureRetryAt = null;
        } catch (RuntimeException failure) {
            log.warn("Push sending failed: {}", failure.getClass().getSimpleName());
            backOff(clock.instant());
        }
    }

    private void backOff(Instant now) {
        failures++;
        Duration delay = BACKOFF_BASE.multipliedBy(1L << Math.min(5, failures - 1));
        failureRetryAt = now.plus(delay.compareTo(MAX_FAILURE_BACKOFF) > 0 ? MAX_FAILURE_BACKOFF : delay);
    }

    /** Sends due deliveries until none are left or the time budget is used; returns deliveries handled. */
    public int drain(Duration budget) {
        return drainRounds(budget).handled();
    }

    /** handled: deliveries handled; emptied: the last read found nothing due; readFailed: a read failed. */
    private record Drained(int handled, boolean emptied, boolean readFailed) { }

    private Drained drainRounds(Duration budget) {
        if (!running.compareAndSet(false, true)) return new Drained(0, false, false);
        try {
            Instant stopAt = clock.instant().plus(budget);
            int handled = 0;
            while (clock.instant().isBefore(stopAt)) {
                lastReadFailed = false;
                int round = round();
                if (lastReadFailed) return new Drained(handled, false, true);
                if (round == 0) return new Drained(handled, true, false);
                handled += round;
            }
            return new Drained(handled, false, false);
        } finally {
            running.set(false);
        }
    }

    /** One claim, send and record cycle. */
    int round() {
        String owner = UUID.randomUUID().toString().replace("-", "");
        Instant now = clock.instant();
        List<Claimed> claimed;
        try {
            claimed = repository.claim(owner, now, now.plus(lease), settings.claimBatch());
        } catch (DataAccessException failure) {
            log.warn("Push claim failed: {}", failure.getClass().getSimpleName());
            lastReadFailed = true;
            return 0;
        }
        if (claimed.isEmpty()) return 0;
        Set<Long> superseded;
        try {
            superseded = repository.superseded(claimed.stream().map(Claimed::deliveryId).toList());
        } catch (DataAccessException failure) {
            log.warn("Push superseded check failed: {}", failure.getClass().getSimpleName());
            superseded = Set.of(); // send as usual; the same tag still keeps one notification per match
        }
        List<Outcome> outcomes = sendAll(claimed, superseded);
        Instant recordedAt = clock.instant();
        transactions.executeWithoutResult(status -> repository.record(owner, outcomes, recordedAt));
        summarize(outcomes);
        return claimed.size();
    }

    private List<Outcome> sendAll(List<Claimed> claimed, Set<Long> superseded) {
        ExecutorService executor = pool();
        List<Future<Outcome>> futures = new ArrayList<>(claimed.size());
        for (Claimed delivery : claimed) {
            // An older event of a match must never replace a newer one on the screen (same tag): drop it unsent.
            futures.add(superseded.contains(delivery.deliveryId())
                    ? CompletableFuture.completedFuture(done(delivery, "EXPIRED", null))
                    : executor.submit(() -> attempt(delivery)));
        }
        long waitMillis = settings.requestTimeout().toMillis() + 5_000;
        List<Outcome> outcomes = new ArrayList<>(claimed.size());
        for (int i = 0; i < futures.size(); i++) {
            Claimed delivery = claimed.get(i);
            try {
                outcomes.add(futures.get(i).get(waitMillis, TimeUnit.MILLISECONDS));
            } catch (TimeoutException | ExecutionException failure) {
                futures.get(i).cancel(true);
                outcomes.add(retry(delivery, clock.instant(), null, null));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                outcomes.add(retry(delivery, clock.instant(), null, null));
            }
        }
        return outcomes;
    }

    Outcome attempt(Claimed delivery) {
        Instant now = clock.instant();
        if (!"ACTIVE".equals(delivery.deviceStatus()) || delivery.endpoint() == null) {
            return done(delivery, "GONE", null);
        }
        if (!now.isBefore(delivery.deadline())) return done(delivery, "EXPIRED", null);
        if (delivery.attempts() > MAX_ATTEMPTS) return done(delivery, "FAILED", null);
        Optional<URI> endpoint = policy.parse(delivery.endpoint());
        if (endpoint.isEmpty()) {
            log.warn("Push delivery {} skipped: endpoint rejected by policy", delivery.deliveryId());
            return done(delivery, "FAILED", null);
        }
        if (settings.dryRun()) return done(delivery, "DRY_RUN", null);

        byte[] body;
        try {
            body = WebPushCrypto.encrypt(payload(delivery).getBytes(StandardCharsets.UTF_8),
                    WebPushCrypto.base64Url(delivery.p256dh()), WebPushCrypto.base64Url(delivery.authSecret()));
        } catch (IllegalArgumentException | IllegalStateException invalidKeys) {
            log.warn("Push delivery {} skipped: subscription keys are invalid", delivery.deliveryId());
            return done(delivery, "FAILED", null);
        }
        long ttl = Math.max(0, Duration.between(now, delivery.deadline()).toSeconds());
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("TTL", Long.toString(ttl));
        headers.put("Content-Encoding", "aes128gcm");
        headers.put("Content-Type", "application/octet-stream");
        headers.put("Urgency", delivery.urgency());
        headers.put("Topic", delivery.fixtureId() == null ? "prismaxi-test" : "match" + delivery.fixtureId());
        headers.put("Authorization", vapid.authorization(endpoint.get()));

        PushTransport.Response response;
        try {
            response = transport.post(endpoint.get(), headers, body);
        } catch (IOException networkError) {
            return retry(delivery, clock.instant(), null, null);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return retry(delivery, clock.instant(), null, null);
        }
        int code = response.status();
        if (code >= 200 && code < 300) return done(delivery, "SENT", code);
        if (code == 404 || code == 410) {
            return new Outcome(delivery.deliveryId(), "GONE", delivery.attempts(), null, code,
                    delivery.deviceId(), delivery.endpointHash());
        }
        if (code == 429) return retry(delivery, clock.instant(), code, retryAfter(response.retryAfter(), clock.instant()));
        if (code == 401 || code == 403) {
            log.warn("PUSH_VAPID_REJECTED status={} delivery={}: check PREMIERHUB_PUSH_VAPID_* (device kept)",
                    code, delivery.deliveryId());
            return done(delivery, "FAILED", code);
        }
        if (code >= 500) return retry(delivery, clock.instant(), code, null);
        return done(delivery, "FAILED", code); // 3xx (redirects are not followed), 400, 413...
    }

    private Outcome retry(Claimed delivery, Instant now, Integer code, Duration retryAfter) {
        if (delivery.attempts() >= MAX_ATTEMPTS) return done(delivery, "FAILED", code);
        Duration delay = retryAfter != null ? retryAfter
                : BACKOFF_BASE.multipliedBy(1L << Math.max(0, Math.min(10, delivery.attempts() - 1)));
        Instant next = now.plus(delay);
        if (!next.isBefore(delivery.deadline())) return done(delivery, "EXPIRED", code);
        return new Outcome(delivery.deliveryId(), "PENDING", delivery.attempts(), next, code, null, null);
    }

    private static Outcome done(Claimed delivery, String status, Integer code) {
        return new Outcome(delivery.deliveryId(), status, delivery.attempts(), null, code, null, null);
    }

    static Duration retryAfter(Optional<String> header, Instant now) {
        Duration fallback = Duration.ofSeconds(60);
        if (header.isEmpty()) return fallback;
        String value = header.get().trim();
        Duration delay;
        if (value.matches("\\d{1,9}")) {
            delay = Duration.ofSeconds(Long.parseLong(value));
        } else {
            try {
                delay = Duration.between(now, ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
            } catch (DateTimeParseException invalid) {
                return fallback;
            }
        }
        if (delay.compareTo(Duration.ofSeconds(1)) < 0) return Duration.ofSeconds(1);
        return delay.compareTo(MAX_RETRY_AFTER) > 0 ? MAX_RETRY_AFTER : delay;
    }

    static String payload(Claimed delivery) {
        return "{\"type\":" + PushJson.string(delivery.type()) + ",\"title\":" + PushJson.string(delivery.title())
                + ",\"body\":" + PushJson.string(delivery.body()) + ",\"url\":" + PushJson.string(delivery.url())
                + ",\"tag\":" + PushJson.string(delivery.tag()) + "}";
    }

    private void summarize(List<Outcome> outcomes) {
        Map<String, AtomicInteger> counts = new HashMap<>();
        for (Outcome outcome : outcomes) counts.computeIfAbsent(outcome.status(), key -> new AtomicInteger()).incrementAndGet();
        log.info("PUSH_SENT handled={} result={} dryRun={}", outcomes.size(), counts, settings.dryRun());
    }

    private ExecutorService pool() {
        ExecutorService current = pool;
        if (current == null) {
            synchronized (this) {
                if (pool == null) {
                    AtomicInteger number = new AtomicInteger();
                    pool = Executors.newFixedThreadPool(settings.sendConcurrency(), runnable -> {
                        Thread thread = new Thread(runnable, "push-send-" + number.incrementAndGet());
                        thread.setDaemon(true);
                        return thread;
                    });
                }
                current = pool;
            }
        }
        return current;
    }

    @PreDestroy
    void shutdown() {
        if (pool != null) pool.shutdownNow();
    }
}
