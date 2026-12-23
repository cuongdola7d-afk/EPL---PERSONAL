package com.premierhub.push;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Push device identity: a 256-bit random value in its own HttpOnly cookie. Only
 * HMAC-SHA-256(push secret, value) reaches the database. Unrelated to the fan-rating guest cookie,
 * the analytics visitorId and the session. Never log the value or its hash.
 */
@Component
class PushDeviceKeys {
    static final String COOKIE = "prismaxi_push_device";
    private static final Duration MAX_AGE = Duration.ofDays(365);
    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final PushSettings settings;
    private final SecureRandom random = new SecureRandom();

    PushDeviceKeys(PushSettings settings) { this.settings = settings; }

    /** Hash of the device cookie in this request, if exactly one well-formed cookie is present. */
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

    /** Creates a new device value and sets the cookie on the response. */
    void issue(HttpServletResponse response) {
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
    }

    String hash(String value) {
        return HexFormat.of().formatHex(
                WebPushCrypto.hmac(settings.deviceSecret(), value.getBytes(StandardCharsets.US_ASCII)));
    }
}
