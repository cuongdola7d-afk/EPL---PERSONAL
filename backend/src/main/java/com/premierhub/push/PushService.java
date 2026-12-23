package com.premierhub.push;

import com.premierhub.accounts.AuthRateLimiter;
import com.premierhub.push.PushRepository.Device;
import com.premierhub.push.PushRepository.Subscription;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/** Device registration, follows, bells and preferences. Every call is idempotent. */
@Service
public class PushService {
    static final int MAX_FOLLOWS = 20;
    static final int MAX_OPEN_BELLS = 50;
    private static final int RETRIES = 3;

    public record Preferences(boolean kickoff, boolean goals, boolean fullTime, boolean night) {
        static final Preferences DEFAULT = new Preferences(true, true, true, false);
    }

    public record MatchBell(int fixtureId, boolean enabled) { }

    public record MeView(boolean enabled, boolean registered, List<Integer> clubs, List<MatchBell> matches,
                         Preferences preferences) {
        static MeView disabled() { return new MeView(false, false, List.of(), List.of(), Preferences.DEFAULT); }
    }

    public record ConfigView(boolean enabled, String vapidPublicKey) { }

    public record SubscriptionRequest(String endpoint, Keys keys) {
        public record Keys(String p256dh, String auth) { }
    }

    public record BellRequest(Boolean enabled) { }

    public record PreferencesRequest(Boolean kickoff, Boolean goals, Boolean fullTime, Boolean night) { }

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
        return new ConfigView(settings.enabled(), settings.enabled() ? settings.vapidPublicKey() : null);
    }

    MeView me(Optional<String> cookieHash) {
        if (!settings.enabled()) return MeView.disabled();
        Optional<Device> device = cookieHash.flatMap(hash -> repository.deviceByCookie(hash, false));
        if (device.isEmpty()) return new MeView(true, false, List.of(), List.of(), Preferences.DEFAULT);
        Device d = device.get();
        return new MeView(true, d.active(), repository.follows(d.id()),
                repository.bells(d.id()).stream().map(b -> new MatchBell(b.fixtureId(), b.enabled())).toList(),
                new Preferences(d.kickoff(), d.goals(), d.fullTime(), d.night()));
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
