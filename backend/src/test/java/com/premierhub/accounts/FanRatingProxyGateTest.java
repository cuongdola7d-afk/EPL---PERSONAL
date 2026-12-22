package com.premierhub.accounts;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** Fan rating ballots are rate limited per IP, so their POSTs must pass the verified proxy gate. */
class FanRatingProxyGateTest {
    private static final String SECRET = "a".repeat(64); // Synthetic test credential, never a deployment secret.
    private static final String BALLOT = "/api/fan-ratings/matches/1000560699/clubs/1000000057/ballot";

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

    @Test void ballotPostWithoutProxyProofIsRejected() throws Exception {
        var response = new MockHttpServletResponse();
        filter().doFilter(request("POST", BALLOT), response, (req, res) -> fail("Unproxied ballot reached the controller"));
        assertEquals(403, response.getStatus());
        assertTrue(response.getContentAsString().contains("AUTH_PROXY_REQUIRED"));
    }

    @Test void proxiedBallotPostUsesTheVerifiedClientIpAndHttps() throws Exception {
        var request = request("POST", BALLOT);
        request.addHeader(AuthProxyFilter.PROXY_SECRET, SECRET);
        request.addHeader("X-Vercel-Forwarded-For", "198.51.100.7");
        request.addHeader("X-Forwarded-For", "192.0.2.99"); // client-controlled, ignored
        var called = new AtomicBoolean();
        filter().doFilter(request, new MockHttpServletResponse(), (wrapped, ignored) -> {
            called.set(true);
            assertTrue(((HttpServletRequest) wrapped).isSecure());
            assertEquals("198.51.100.7",
                    new AuthClientIpResolver(new AuthRateLimitSettings(), "none").resolve((HttpServletRequest) wrapped));
        });
        assertTrue(called.get());
    }

    @Test void publicReadsAreNotGated() throws Exception {
        for (String path : new String[] {"/api/fan-ratings/matches/1000560699", "/api/fan-ratings/rounds/16/gaps"}) {
            var called = new AtomicBoolean();
            filter().doFilter(request("GET", path), new MockHttpServletResponse(), (req, res) -> called.set(true));
            assertTrue(called.get(), path);
        }
    }
}
