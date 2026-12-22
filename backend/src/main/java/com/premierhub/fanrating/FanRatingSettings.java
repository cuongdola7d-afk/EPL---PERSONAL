package com.premierhub.fanrating;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.HexFormat;

/**
 * Configuration of "Fan chấm điểm". The feature is off by default; enabling it without a valid
 * guest secret fails at startup instead of silently storing weak or unkeyed guest identifiers.
 */
@Component
public class FanRatingSettings {
    private final boolean enabled;
    private final byte[] guestSecret;
    private final Duration window;
    private final int minVotes;
    private final boolean secureCookie;

    public FanRatingSettings(Environment environment) {
        enabled = environment.getProperty("premierhub.fan-rating.enabled", Boolean.class, false);
        window = environment.getProperty("premierhub.fan-rating.window", Duration.class, Duration.ofDays(7));
        minVotes = environment.getProperty("premierhub.fan-rating.min-votes", Integer.class, 5);
        secureCookie = environment.getProperty("server.servlet.session.cookie.secure", Boolean.class, false);
        if (window.compareTo(Duration.ofHours(1)) < 0 || window.compareTo(Duration.ofDays(60)) > 0) {
            throw new IllegalArgumentException("premierhub.fan-rating.window must be between 1 hour and 60 days.");
        }
        if (minVotes < 1 || minVotes > 1000) {
            throw new IllegalArgumentException("premierhub.fan-rating.min-votes must be between 1 and 1000.");
        }
        String secret = environment.getProperty("PREMIERHUB_FAN_RATING_GUEST_SECRET", "");
        if (!enabled) {
            guestSecret = new byte[0];
        } else if (secret.matches("[0-9a-fA-F]{64}")) {
            guestSecret = HexFormat.of().parseHex(secret);
        } else {
            throw new IllegalArgumentException(
                    "PREMIERHUB_FAN_RATING_ENABLED=true requires PREMIERHUB_FAN_RATING_GUEST_SECRET (32 bytes as 64 hex characters).");
        }
    }

    public boolean enabled() { return enabled; }
    byte[] guestSecret() { return guestSecret.clone(); }
    public Duration window() { return window; }
    public int minVotes() { return minVotes; }
    boolean secureCookie() { return secureCookie; }
}
