package com.premierhub.accounts;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** Web Push writes are rate limited per IP, so PUT/DELETE/POST must pass the verified proxy gate. */
class PushProxyGateTest {
    private static final String SECRET = "b".repeat(64); // Synthetic test credential, never a deployment secret.

    private AuthProxyFilter filter() {
        return new AuthProxyFilter(new AuthProxySettings(new MockEnvironment()
                .withProperty("premierhub.auth-proxy.enabled", "true")
                .withProperty("PREMIERHUB_AUTH_PROXY_SECRET", SECRET)
                .withProperty("PREMIERHUB_AUTH_PUBLIC_ORIGIN", "https://prismaxi.vercel.app")
                .withProperty("server.servlet.session.cookie.secure", "true")));
    }

    private static MockHttpServletRequest request(String method, String path) {
        var request = new MockHttpServletRequest(method, path);
        request.setServletPath(path);
        request.setRemoteAddr("10.0.0.2");
        return request;
    }

    @Test void writesWithoutProxyProofAreRejected() throws Exception {
        String[][] writes = {{"PUT", "/api/push/subscription"}, {"DELETE", "/api/push/subscription"},
                {"PUT", "/api/push/follows/1"}, {"DELETE", "/api/push/matches/7"}, {"PUT", "/api/push/preferences"},
                {"POST", "/api/push/test"}};
        for (String[] write : writes) {
            var response = new MockHttpServletResponse();
            filter().doFilter(request(write[0], write[1]), response, (req, res) -> fail("Unproxied write reached " + write[1]));
            assertEquals(403, response.getStatus(), write[0] + " " + write[1]);
        }
    }

    @Test void proxiedWriteUsesTheVerifiedClientIp() throws Exception {
        var request = request("PUT", "/api/push/follows/1");
        request.addHeader(AuthProxyFilter.PROXY_SECRET, SECRET);
        request.addHeader("X-Vercel-Forwarded-For", "198.51.100.8");
        request.addHeader("X-Forwarded-For", "192.0.2.99"); // client-controlled, ignored
        var called = new AtomicBoolean();
        filter().doFilter(request, new MockHttpServletResponse(), (wrapped, ignored) -> {
            called.set(true);
            assertEquals("198.51.100.8",
                    new AuthClientIpResolver(new AuthRateLimitSettings(), "none").resolve((HttpServletRequest) wrapped));
        });
        assertTrue(called.get());
    }

    @Test void readsAndPreflightsAreNotGated() throws Exception {
        for (String[] read : new String[][] {{"GET", "/api/push/config"}, {"GET", "/api/push/me"},
                {"OPTIONS", "/api/push/follows/1"}}) {
            var called = new AtomicBoolean();
            filter().doFilter(request(read[0], read[1]), new MockHttpServletResponse(), (req, res) -> called.set(true));
            assertTrue(called.get(), read[0] + " " + read[1]);
        }
    }
}
