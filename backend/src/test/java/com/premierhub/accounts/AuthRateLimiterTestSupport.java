package com.premierhub.accounts;

import java.util.function.LongSupplier;

/** Test-only access to the ticker-driven limiter for integration tests outside this package. */
public final class AuthRateLimiterTestSupport {
    private AuthRateLimiterTestSupport() { }

    public static AuthRateLimiter withTicker(AuthRateLimitSettings settings, LongSupplier ticker) {
        return new AuthRateLimiter(settings, ticker);
    }
}
