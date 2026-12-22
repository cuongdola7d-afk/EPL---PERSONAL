package com.premierhub.fanrating;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Guest identity for fan ratings: a 256-bit random value in its own HttpOnly cookie.
 * Only HMAC-SHA-256(secret, value) reaches the database. Never log either value.
 * Independent of the analytics visitorId and of the session cookie.
 */
@Component
class GuestKeys {
    static final String COOKIE = "prismaxi_fan_guest";
    private static final Duration MAX_AGE = Duration.ofDays(365);
    private static final java.util.regex.Pattern FORMAT = java.util.regex.Pattern.compile("[A-Za-z0-9_-]{43}");

    private final FanRatingSettings settings;
    private final SecureRandom random = new SecureRandom();

    GuestKeys(FanRatingSettings settings) { this.settings = settings; }

    /** Hash of the guest cookie in this request, if present and well-formed. */
    Optional<String> current(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return Optional.empty();
        String value = null;
        for (Cookie cookie : cookies) {
            if (COOKIE.equals(cookie.getName())) {
                if (value != null) return Optional.empty(); // ambiguous: two cookies with the same name
                value = cookie.getValue();
            }
        }
        if (value == null || !FORMAT.matcher(value).matches()) return Optional.empty();
        return Optional.of(hash(value));
    }

    /** Creates a new guest value, sets the cookie on the response and returns its hash. */
    String issue(HttpServletResponse response) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String value = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        ResponseCookie cookie = ResponseCookie.from(COOKIE, value)
                .httpOnly(true)
                .secure(settings.secureCookie())
                .sameSite("Lax")
                .path("/")
                .maxAge(MAX_AGE)
                .build();
        response.addHeader("Set-Cookie", cookie.toString());
        return hash(value);
    }

    String hash(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(settings.guestSecret(), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("HmacSHA256 is unavailable", impossible);
        }
    }
}
