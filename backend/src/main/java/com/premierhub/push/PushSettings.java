package com.premierhub.push;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Duration;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;

/**
 * Configuration of Web Push. Off by default and in dry-run by default. Turning it on without valid
 * VAPID keys or a device-cookie secret fails at startup instead of running half-configured.
 * Secret values are read from environment variables and never logged.
 */
@Component
public class PushSettings {
    static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");

    private final boolean enabled;
    private final boolean dryRun;
    private final boolean secureCookie;
    private final byte[] deviceSecret;
    private final byte[] vapidPublic;
    private final ECPrivateKey vapidPrivate;
    private final String vapidSubject;
    private final LocalTime nightStart;
    private final LocalTime nightEnd;
    private final Duration fullTimeWait;
    private final int sendConcurrency;
    private final Duration requestTimeout;
    private final int claimBatch;

    public PushSettings(Environment environment) {
        enabled = environment.getProperty("premierhub.push.enabled", Boolean.class, false);
        dryRun = environment.getProperty("premierhub.push.dry-run", Boolean.class, true);
        secureCookie = environment.getProperty("server.servlet.session.cookie.secure", Boolean.class, false);
        nightStart = time(environment, "premierhub.push.night-start", "02:00");
        nightEnd = time(environment, "premierhub.push.night-end", "07:00");
        fullTimeWait = environment.getProperty("premierhub.push.full-time-wait", Duration.class, Duration.ofMinutes(15));
        sendConcurrency = environment.getProperty("premierhub.push.send-concurrency", Integer.class, 16);
        requestTimeout = environment.getProperty("premierhub.push.request-timeout", Duration.class, Duration.ofSeconds(10));
        claimBatch = environment.getProperty("premierhub.push.claim-batch", Integer.class, 200);
        if (sendConcurrency < 1 || sendConcurrency > 128) {
            throw new IllegalArgumentException("premierhub.push.send-concurrency must be between 1 and 128.");
        }
        if (claimBatch < 1 || claimBatch > 2000) {
            throw new IllegalArgumentException("premierhub.push.claim-batch must be between 1 and 2000.");
        }
        if (requestTimeout.isNegative() || requestTimeout.isZero() || requestTimeout.compareTo(Duration.ofSeconds(60)) > 0) {
            throw new IllegalArgumentException("premierhub.push.request-timeout must be between 1 ms and 60 s.");
        }
        if (fullTimeWait.isNegative() || fullTimeWait.compareTo(Duration.ofHours(2)) > 0) {
            throw new IllegalArgumentException("premierhub.push.full-time-wait must be between 0 and 2 hours.");
        }
        if (!enabled) {
            deviceSecret = new byte[0];
            vapidPublic = new byte[0];
            vapidPrivate = null;
            vapidSubject = "";
            return;
        }
        String secret = environment.getProperty("PREMIERHUB_PUSH_DEVICE_SECRET", "");
        if (!secret.matches("[0-9a-fA-F]{64}")) {
            throw new IllegalArgumentException(
                    "PREMIERHUB_PUSH_ENABLED=true requires PREMIERHUB_PUSH_DEVICE_SECRET (32 bytes as 64 hex characters).");
        }
        deviceSecret = HexFormat.of().parseHex(secret);
        ECPublicKey publicKey;
        try {
            vapidPublic = WebPushCrypto.base64Url(environment.getProperty("PREMIERHUB_PUSH_VAPID_PUBLIC_KEY", ""));
            publicKey = WebPushCrypto.publicKey(vapidPublic);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("PREMIERHUB_PUSH_ENABLED=true requires PREMIERHUB_PUSH_VAPID_PUBLIC_KEY "
                    + "(uncompressed P-256 public key, 65 bytes, base64url).");
        }
        try {
            vapidPrivate = WebPushCrypto.privateKey(
                    WebPushCrypto.base64Url(environment.getProperty("PREMIERHUB_PUSH_VAPID_PRIVATE_KEY", "")));
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("PREMIERHUB_PUSH_ENABLED=true requires PREMIERHUB_PUSH_VAPID_PRIVATE_KEY "
                    + "(P-256 private key, 32 bytes, base64url).");
        }
        if (!VapidSigner.matches(vapidPrivate, publicKey)) {
            throw new IllegalArgumentException(
                    "PREMIERHUB_PUSH_VAPID_PUBLIC_KEY and PREMIERHUB_PUSH_VAPID_PRIVATE_KEY are not one key pair.");
        }
        vapidSubject = environment.getProperty("PREMIERHUB_PUSH_VAPID_SUBJECT", "").trim();
        if (!validSubject(vapidSubject)) {
            throw new IllegalArgumentException(
                    "PREMIERHUB_PUSH_ENABLED=true requires PREMIERHUB_PUSH_VAPID_SUBJECT (mailto: address or https: URL).");
        }
    }

    public boolean enabled() { return enabled; }
    public boolean dryRun() { return dryRun; }
    boolean secureCookie() { return secureCookie; }
    byte[] deviceSecret() { return deviceSecret.clone(); }
    /** base64url VAPID public key for the browser's applicationServerKey; empty when disabled. */
    public String vapidPublicKey() { return enabled ? WebPushCrypto.base64Url(vapidPublic) : ""; }
    byte[] vapidPublicBytes() { return vapidPublic.clone(); }
    ECPrivateKey vapidPrivate() { return vapidPrivate; }
    String vapidSubject() { return vapidSubject; }
    Duration fullTimeWait() { return fullTimeWait; }
    int sendConcurrency() { return sendConcurrency; }
    Duration requestTimeout() { return requestTimeout; }
    int claimBatch() { return claimBatch; }

    /** True inside the quiet window (Vietnam time), start inclusive, end exclusive; wraps midnight. */
    boolean isNight(LocalTime time) {
        if (nightStart.equals(nightEnd)) return false;
        if (nightStart.isBefore(nightEnd)) return !time.isBefore(nightStart) && time.isBefore(nightEnd);
        return !time.isBefore(nightStart) || time.isBefore(nightEnd);
    }

    private static boolean validSubject(String subject) {
        if (subject.matches("mailto:[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) return true;
        try {
            URI uri = URI.create(subject);
            return "https".equals(uri.getScheme()) && uri.getHost() != null;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static LocalTime time(Environment environment, String name, String fallback) {
        String value = environment.getProperty(name, fallback);
        try {
            return LocalTime.parse(value);
        } catch (DateTimeParseException invalid) {
            throw new IllegalArgumentException(name + " must be a time such as 02:00.");
        }
    }
}
