package com.premierhub.push;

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

    private final PushSettings settings;
    private final PushRepository repository;
    private final PushEndpointPolicy policy;
    private final PushTransport transport;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final VapidSigner vapid;
    private final Duration lease;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile ExecutorService pool;

    public PushSender(PushSettings settings, PushRepository repository, PushEndpointPolicy policy, PushTransport transport,
                      TransactionTemplate transactions, @Qualifier("pushClock") Clock clock) {
        this.settings = settings;
        this.repository = repository;
        this.policy = policy;
        this.transport = transport;
        this.transactions = transactions;
        this.clock = clock;
        this.vapid = settings.enabled()
                ? new VapidSigner(settings.vapidPrivate(), settings.vapidPublicBytes(), settings.vapidSubject(), clock)
                : null;
        int rounds = (settings.claimBatch() + settings.sendConcurrency() - 1) / settings.sendConcurrency();
        // Longer than the slowest possible round, so a live sender never loses its lease to another instance.
        this.lease = settings.requestTimeout().multipliedBy(rounds).plusSeconds(30);
    }

    /** Run by {@link PushScheduling} on a push thread, not by {@code @Scheduled}. */
    public void scheduledTick() {
        if (!settings.enabled()) return;
        try {
            drain(Duration.ofSeconds(50));
        } catch (RuntimeException failure) {
            log.warn("Push sending failed: {}", failure.getClass().getSimpleName());
        }
    }

    /** Sends due deliveries until none are left or the time budget is used; returns deliveries handled. */
    public int drain(Duration budget) {
        if (!running.compareAndSet(false, true)) return 0;
        try {
            Instant stopAt = clock.instant().plus(budget);
            int handled = 0;
            while (clock.instant().isBefore(stopAt)) {
                int round = round();
                if (round == 0) break;
                handled += round;
            }
            return handled;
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
