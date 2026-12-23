package com.premierhub.push;

import com.premierhub.accounts.AuthRateLimiter;
import com.premierhub.push.PushRepository.Club;
import com.premierhub.push.PushRepository.Device;
import com.premierhub.push.PushRepository.InboxItem;
import com.premierhub.push.PushRepository.Subscription;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/** Device registration, follows, bells and preferences. Every call is idempotent. */
@Service
public class PushService {
    static final int MAX_FOLLOWS = 20;
    static final int MAX_OPEN_BELLS = 50;
    static final Duration INBOX_DAYS = Duration.ofDays(30);
    static final int INBOX_LIMIT = 100;
    private static final int RETRIES = 3;

    public record Preferences(boolean kickoff, boolean goals, boolean redCards, boolean fullTime, boolean night) {
        static final Preferences DEFAULT = new Preferences(true, true, true, true, false);
    }

    public record ClubView(int id, String name) {
        static ClubView of(Club club) { return new ClubView(club.id(), club.name()); }
    }

    /** A bell on a match that is not over yet. */
    public record MatchBell(int fixtureId, boolean enabled, ClubView home, ClubView away) { }

    public record MeView(boolean enabled, boolean registered, List<Integer> clubs, List<MatchBell> matches,
                         Preferences preferences, int unread) {
        static MeView disabled() { return new MeView(false, false, List.of(), List.of(), Preferences.DEFAULT, 0); }
    }

    /** {@code visible}: the bells may be shown, only when push is on and really sends (not a dry run). */
    public record ConfigView(boolean enabled, boolean visible, String vapidPublicKey) { }

    public record InboxEntry(long id, String type, String title, String body, String url, Instant createdAt,
                             boolean read) { }

    public record InboxMatch(int fixtureId, ClubView home, ClubView away, List<InboxEntry> items) { }

    public record InboxView(int unread, List<InboxMatch> matches) {
        static final InboxView EMPTY = new InboxView(0, List.of());
    }

    public record SeenRequest(Long eventId) { }

    public record SubscriptionRequest(String endpoint, Keys keys) {
        public record Keys(String p256dh, String auth) { }
    }

    public record BellRequest(Boolean enabled) { }

    /** {@code redCards} may be left out (older pages): it then keeps its current value. */
    public record PreferencesRequest(Boolean kickoff, Boolean goals, Boolean fullTime, Boolean night, Boolean redCards) { }

    private final PushSettings settings;
    private final PushRepository repository;
    private final PushEndpointPolicy policy;
    private final PushEvents events;
    private final AuthRateLimiter limits;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public PushService(PushSettings settings, PushRepository repository, PushEndpointPolicy policy, PushEvents events,
                       AuthRateLimiter limits, TransactionTemplate transactions, @Qualifier("pushClock") Clock clock) {
        this.settings = settings;
        this.repository = repository;
        this.policy = policy;
        this.events = events;
        this.limits = limits;
        this.transactions = transactions;
        this.clock = clock;
    }

    public boolean enabled() { return settings.enabled(); }

    ConfigView config() {
        return new ConfigView(settings.enabled(), settings.enabled() && !settings.dryRun(),
                settings.enabled() ? settings.vapidPublicKey() : null);
    }

    MeView me(Optional<String> cookieHash) {
        if (!settings.enabled()) return MeView.disabled();
        Optional<Device> device = cookieHash.flatMap(hash -> repository.deviceByCookie(hash, false));
        if (device.isEmpty()) return new MeView(true, false, List.of(), List.of(), Preferences.DEFAULT, 0);
        Device d = device.get();
        return new MeView(true, d.active(), repository.follows(d.id()),
                repository.openBells(d.id()).stream().map(b -> new MatchBell(b.fixtureId(), b.enabled(),
                        ClubView.of(b.home()), ClubView.of(b.away()))).toList(),
                new Preferences(d.kickoff(), d.goals(), d.redCards(), d.fullTime(), d.night()),
                inbox(d.id()).unread());
    }

    // ---- inbox ----

    /** Notifications of this device in the last 30 days (at most 100), grouped per match, newest first. */
    InboxView inbox(Optional<String> cookieHash) {
        if (!settings.enabled()) return InboxView.EMPTY;
        return cookieHash.flatMap(hash -> repository.deviceByCookie(hash, false))
                .map(device -> inbox(device.id())).orElse(InboxView.EMPTY);
    }

    private InboxView inbox(long deviceId) {
        List<InboxItem> items = repository.inbox(deviceId, clock.instant().minus(INBOX_DAYS), INBOX_LIMIT);
        Map<Integer, List<InboxEntry>> byMatch = new LinkedHashMap<>(); // first item of each match is its newest
        Map<Integer, InboxItem> firsts = new LinkedHashMap<>();
        int unread = 0;
        for (InboxItem item : items) {
            if (!item.read()) unread++;
            firsts.putIfAbsent(item.fixtureId(), item);
            byMatch.computeIfAbsent(item.fixtureId(), id -> new ArrayList<>()).add(new InboxEntry(item.id(), item.type(),
                    item.title(), item.body(), item.url(), item.createdAt(), item.read()));
        }
        List<InboxMatch> matches = new ArrayList<>();
        for (Map.Entry<Integer, List<InboxEntry>> entry : byMatch.entrySet()) {
            InboxItem first = firsts.get(entry.getKey());
            matches.add(new InboxMatch(entry.getKey(), ClubView.of(first.home()), ClubView.of(first.away()),
                    List.copyOf(entry.getValue())));
        }
        return new InboxView(unread, List.copyOf(matches));
    }

    /**
     * Marks the inbox read up to the given event, the newest one the browser has received: a notification that
     * arrives later stays unread. The mark only moves forward. Without a device or for another device's event: no-op.
     */
    void seen(Optional<String> cookieHash, SeenRequest request) {
        if (request == null || request.eventId() == null || request.eventId() <= 0) throw new PushException(400, "PUSH_INPUT");
        cookieHash.flatMap(hash -> repository.deviceByCookie(hash, false)).ifPresent(device ->
                repository.inboxEventTime(device.id(), request.eventId(), clock.instant().minus(INBOX_DAYS))
                        .ifPresent(createdAt -> repository.markSeen(device.id(), createdAt, request.eventId())));
    }

    // ---- subscription ----

    void subscribe(String cookieHash, SubscriptionRequest request) {
        Subscription subscription = validate(request);
        retrying(() -> transactions.execute(status -> {
            Instant now = clock.instant();
            Optional<Device> byEndpoint = repository.deviceByEndpoint(subscription.endpointHash(), true);
            Optional<Device> byCookie = repository.deviceByCookie(cookieHash, true);
            if (byEndpoint.isPresent()) {
                Device owner = byEndpoint.get();
                if (byCookie.isPresent() && byCookie.get().id() == owner.id()) {
                    repository.setSubscription(owner.id(), cookieHash, subscription, now);
                    return null;
                }
                // Same endpoint from a browser that lost its cookie: reattach only when the auth secret matches too.
                if (!MessageDigest.isEqual(owner.authSecret().getBytes(StandardCharsets.US_ASCII),
                        subscription.authSecret().getBytes(StandardCharsets.US_ASCII))) {
                    throw new PushException(409, "ENDPOINT_IN_USE");
                }
                byCookie.ifPresent(other -> repository.mergeAndDelete(other.id(), owner.id()));
                repository.setSubscription(owner.id(), cookieHash, subscription, now);
                return null;
            }
            if (byCookie.isPresent()) {
                repository.setSubscription(byCookie.get().id(), cookieHash, subscription, now);
            } else {
                repository.insertDevice(cookieHash, subscription, now);
            }
            return null;
        }));
    }

    void unsubscribe(String cookieHash) {
        repository.deviceByCookie(cookieHash, false).ifPresent(d -> repository.clearSubscription(d.id(), clock.instant()));
    }

    // ---- follows ----

    void follow(String cookieHash, int clubId) {
        if (!repository.clubInSeason(clubId)) throw new PushException(404, "CLUB_NOT_FOUND");
        retrying(() -> transactions.execute(status -> {
            Instant now = clock.instant();
            long deviceId = ensureDevice(cookieHash, now);
            repository.lockDevice(deviceId);
            if (repository.follows(deviceId, clubId)) return null;
            if (repository.followCount(deviceId) >= MAX_FOLLOWS) throw new PushException(409, "FOLLOW_LIMIT");
            repository.insertFollow(deviceId, clubId, now);
            repository.touch(deviceId, now);
            return null;
        }));
    }

    void unfollow(String cookieHash, int clubId) {
        repository.deviceByCookie(cookieHash, false).ifPresent(d -> repository.deleteFollow(d.id(), clubId));
    }

    // ---- bells ----

    void bell(String cookieHash, int fixtureId, BellRequest request) {
        if (request == null || request.enabled() == null) throw new PushException(400, "PUSH_INPUT");
        if (!repository.fixtureInSeason(fixtureId)) throw new PushException(404, "FIXTURE_NOT_FOUND");
        boolean enabled = request.enabled();
        retrying(() -> transactions.execute(status -> {
            Instant now = clock.instant();
            long deviceId = ensureDevice(cookieHash, now);
            repository.lockDevice(deviceId);
            if (repository.hasBell(deviceId, fixtureId)) {
                repository.updateBell(deviceId, fixtureId, enabled, now);
            } else {
                if (repository.openBellCount(deviceId) >= MAX_OPEN_BELLS) throw new PushException(409, "MATCH_LIMIT");
                repository.insertBell(deviceId, fixtureId, enabled, now);
            }
            repository.touch(deviceId, now);
            return null;
        }));
    }

    void clearBell(String cookieHash, int fixtureId) {
        repository.deviceByCookie(cookieHash, false).ifPresent(d -> repository.deleteBell(d.id(), fixtureId));
    }

    // ---- preferences and test ----

    void preferences(String cookieHash, PreferencesRequest request) {
        if (request == null || request.kickoff() == null || request.goals() == null || request.fullTime() == null
                || request.night() == null) {
            throw new PushException(400, "PUSH_INPUT");
        }
        retrying(() -> transactions.execute(status -> {
            Instant now = clock.instant();
            long deviceId = ensureDevice(cookieHash, now);
            repository.updatePreferences(deviceId, request.kickoff(), request.goals(), request.fullTime(), request.night(), now);
            if (request.redCards() != null) repository.updateRedCards(deviceId, request.redCards());
            return null;
        }));
    }

    void test(String cookieHash) {
        Device device = repository.deviceByCookie(cookieHash, false)
                .filter(Device::active)
                .orElseThrow(() -> new PushException(409, "SUBSCRIPTION_REQUIRED"));
        limits.pushTest(Long.toString(device.id()));
        transactions.executeWithoutResult(status -> events.createTest(device.id(), clock.instant()));
    }

    // ---- helpers ----

    private long ensureDevice(String cookieHash, Instant now) {
        Optional<Device> device = repository.deviceByCookie(cookieHash, false);
        return device.isPresent() ? device.get().id() : repository.insertDevice(cookieHash, null, now);
    }

    /** A parallel request may insert the same device or row first; the retry then sees it and is a no-op. */
    private static void retrying(Supplier<?> work) {
        for (int attempt = 1; ; attempt++) {
            try {
                work.get();
                return;
            } catch (DuplicateKeyException race) {
                if (attempt >= RETRIES) throw race;
            }
        }
    }

    private Subscription validate(SubscriptionRequest request) {
        if (request == null || request.endpoint() == null || request.keys() == null) {
            throw new PushException(400, "PUSH_INPUT");
        }
        if (policy.parse(request.endpoint()).isEmpty()) throw new PushException(400, "ENDPOINT_NOT_ALLOWED");
        try {
            byte[] p256dh = WebPushCrypto.base64Url(request.keys().p256dh());
            WebPushCrypto.publicKey(p256dh);
            byte[] auth = WebPushCrypto.base64Url(request.keys().auth());
            if (auth.length != 16) throw new IllegalArgumentException("auth must be 16 bytes");
            return new Subscription(request.endpoint(), sha256(request.endpoint()),
                    WebPushCrypto.base64Url(p256dh), WebPushCrypto.base64Url(auth));
        } catch (IllegalArgumentException invalid) {
            throw new PushException(400, "INVALID_KEYS");
        }
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
}
