package com.premierhub.push;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(OutputCaptureExtension.class)
class PushApiIntegrationTest extends PushIntegrationSupport {
    private static final String API = "/api/push";
    private static final String P256DH = WebPushCrypto.base64Url(RECEIVER_PUBLIC);
    private static final String AUTH_KEY = WebPushCrypto.base64Url(AUTH);

    private Cookie newCookie() throws Exception {
        MvcResult result = mvc.perform(get(API + "/me")).andExpect(status().isOk()).andReturn();
        Cookie cookie = result.getResponse().getCookie(PushDeviceKeys.COOKIE);
        assertNotNull(cookie);
        return new Cookie(cookie.getName(), cookie.getValue());
    }

    private static String subscription(String endpoint, String p256dh, String auth) {
        return "{\"endpoint\":\"" + endpoint + "\",\"expirationTime\":null,\"keys\":{\"p256dh\":\"" + p256dh
                + "\",\"auth\":\"" + auth + "\"}}";
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private void subscribe(Cookie cookie, String endpoint) throws Exception {
        mvc.perform(json(put(API + "/subscription"), subscription(endpoint, P256DH, AUTH_KEY)).cookie(cookie).with(csrf()))
                .andExpect(status().isNoContent());
    }

    private int devices() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM push_devices", Integer.class);
    }

    @Test
    void configAndMeWithoutCookieIssueTheCookieButWriteNothing() throws Exception {
        mvc.perform(get(API + "/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.vapidPublicKey").value("BDy_pO4nwWqtI5pLMijyEl0mj-CgvRiYodTpo1e9oYY31nOxQfnhWCLI_L2W__T7o-hTC3sihTVHt-pliqZe0eg"));
        mvc.perform(get(API + "/me"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Set-Cookie", containsString(PushDeviceKeys.COOKIE + "=")))
                .andExpect(header().string("Set-Cookie", containsString("HttpOnly")))
                .andExpect(header().string("Set-Cookie", containsString("SameSite=Lax")))
                .andExpect(header().string("Set-Cookie", not(containsString("prismaxi_fan_guest"))))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.registered").value(false))
                .andExpect(jsonPath("$.clubs", hasSize(0)))
                .andExpect(jsonPath("$.preferences.kickoff").value(true))
                .andExpect(jsonPath("$.preferences.night").value(false));
        assertEquals(0, devices());
    }

    @Test
    void meWithACookieDoesNotIssueANewOne() throws Exception {
        Cookie cookie = newCookie();
        mvc.perform(get(API + "/me").cookie(cookie))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void writesWithoutTheCookieAreRejected() throws Exception {
        mvc.perform(json(put(API + "/subscription"), subscription(server.endpoint("x"), P256DH, AUTH_KEY)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DEVICE_COOKIE_REQUIRED"))
                .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(put(API + "/follows/" + HOME).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DEVICE_COOKIE_REQUIRED"));
        assertEquals(0, devices());
    }

    @Test
    void writesWithoutCsrfAreRejected() throws Exception {
        Cookie cookie = newCookie();
        mvc.perform(put(API + "/follows/" + HOME).cookie(cookie)).andExpect(status().isForbidden());
        mvc.perform(delete(API + "/subscription").cookie(cookie)).andExpect(status().isForbidden());
        mvc.perform(post(API + "/test").cookie(cookie)).andExpect(status().isForbidden());
        assertEquals(0, devices());
    }

    @Test
    void everyCallIsIdempotentAndMeReflectsTheState() throws Exception {
        Cookie cookie = newCookie();
        subscribe(cookie, server.endpoint("phone"));
        subscribe(cookie, server.endpoint("phone"));
        for (int i = 0; i < 2; i++) {
            mvc.perform(put(API + "/follows/" + HOME).cookie(cookie).with(csrf())).andExpect(status().isNoContent());
            mvc.perform(put(API + "/follows/" + OTHER).cookie(cookie).with(csrf())).andExpect(status().isNoContent());
            mvc.perform(json(put(API + "/matches/" + MATCH), "{\"enabled\":false}").cookie(cookie).with(csrf()))
                    .andExpect(status().isNoContent());
            mvc.perform(json(put(API + "/preferences"), "{\"kickoff\":false,\"goals\":true,\"fullTime\":true,\"night\":true}")
                    .cookie(cookie).with(csrf())).andExpect(status().isNoContent());
            mvc.perform(delete(API + "/follows/" + OTHER).cookie(cookie).with(csrf())).andExpect(status().isNoContent());
        }
        assertEquals(1, devices());
        mvc.perform(get(API + "/me").cookie(cookie))
                .andExpect(jsonPath("$.registered").value(true))
                .andExpect(jsonPath("$.clubs", hasSize(1)))
                .andExpect(jsonPath("$.clubs[0]").value(HOME))
                .andExpect(jsonPath("$.matches[0].fixtureId").value(MATCH))
                .andExpect(jsonPath("$.matches[0].enabled").value(false))
                .andExpect(jsonPath("$.preferences.kickoff").value(false))
                .andExpect(jsonPath("$.preferences.night").value(true));

        mvc.perform(json(put(API + "/matches/" + MATCH), "{\"enabled\":true}").cookie(cookie).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get(API + "/me").cookie(cookie)).andExpect(jsonPath("$.matches[0].enabled").value(true));
        for (int i = 0; i < 2; i++) {
            mvc.perform(delete(API + "/matches/" + MATCH).cookie(cookie).with(csrf())).andExpect(status().isNoContent());
        }
        mvc.perform(get(API + "/me").cookie(cookie)).andExpect(jsonPath("$.matches", hasSize(0)));

        for (int i = 0; i < 2; i++) {
            mvc.perform(delete(API + "/subscription").cookie(cookie).with(csrf())).andExpect(status().isNoContent());
        }
        mvc.perform(get(API + "/me").cookie(cookie))
                .andExpect(jsonPath("$.registered").value(false))
                .andExpect(jsonPath("$.clubs", hasSize(1)));
    }

    @Test
    void parallelRegistrationsGiveOneDevice() throws Exception {
        Cookie cookie = newCookie();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return mvc.perform(json(put(API + "/subscription"), subscription(server.endpoint("race"), P256DH, AUTH_KEY))
                            .cookie(cookie).with(csrf())).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> result : results) assertEquals(204, result.get());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, devices());
    }

    @Test
    void lostCookieReattachesToTheOldDevice() throws Exception {
        Cookie old = newCookie();
        subscribe(old, server.endpoint("phone"));
        mvc.perform(put(API + "/follows/" + HOME).cookie(old).with(csrf())).andExpect(status().isNoContent());
        long deviceId = jdbc.queryForObject("SELECT id FROM push_devices", Long.class);

        Cookie fresh = newCookie();
        mvc.perform(put(API + "/follows/" + OTHER).cookie(fresh).with(csrf())).andExpect(status().isNoContent());
        assertEquals(2, devices(), "the new cookie got its own device before re-subscribing");
        subscribe(fresh, server.endpoint("phone"));

        assertEquals(1, devices(), "no second device for the same subscription");
        assertEquals(deviceId, jdbc.queryForObject("SELECT id FROM push_devices", Long.class));
        mvc.perform(get(API + "/me").cookie(fresh))
                .andExpect(jsonPath("$.registered").value(true))
                .andExpect(jsonPath("$.clubs", hasSize(2)));
        mvc.perform(get(API + "/me").cookie(old)).andExpect(jsonPath("$.registered").value(false));
    }

    @Test
    void sameEndpointWithAnotherAuthKeyIsNotReattached() throws Exception {
        Cookie owner = newCookie();
        subscribe(owner, server.endpoint("phone"));
        Cookie other = newCookie();
        mvc.perform(json(put(API + "/subscription"), subscription(server.endpoint("phone"), P256DH,
                        WebPushCrypto.base64Url("fedcba9876543210".getBytes()))).cookie(other).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ENDPOINT_IN_USE"));
        mvc.perform(get(API + "/me").cookie(owner)).andExpect(jsonPath("$.registered").value(true));
    }

    @Test
    void rejectsEndpointsOutsideTheAllowlistAndBadKeys() throws Exception {
        Cookie cookie = newCookie();
        for (String endpoint : List.of("https://localhost/push", "http://example.com/push", "https://10.0.0.1/p",
                "https://fcm.googleapis.com.evil.example/p", "https://fcm.googleapis.com:8443/p")) {
            mvc.perform(json(put(API + "/subscription"), subscription(endpoint, P256DH, AUTH_KEY)).cookie(cookie).with(csrf()))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ENDPOINT_NOT_ALLOWED"));
        }
        byte[] broken = RECEIVER_PUBLIC.clone();
        broken[64] ^= 1; // Y no longer matches X: not a point on P-256
        String notOnCurve = WebPushCrypto.base64Url(broken);
        mvc.perform(json(put(API + "/subscription"), subscription(server.endpoint("x"), notOnCurve, AUTH_KEY))
                        .cookie(cookie).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_KEYS"));
        mvc.perform(json(put(API + "/subscription"), subscription(server.endpoint("x"), P256DH, "c2hvcnQ"))
                        .cookie(cookie).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_KEYS"));
        mvc.perform(json(put(API + "/subscription"), "{\"endpoint\":").cookie(cookie).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PUSH_INPUT"));
        mvc.perform(json(put(API + "/matches/" + MATCH), "{}").cookie(cookie).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PUSH_INPUT"));
        assertEquals(0, devices());
    }

    @Test
    void unknownClubsAndMatchesAreRejected() throws Exception {
        Cookie cookie = newCookie();
        mvc.perform(put(API + "/follows/999").cookie(cookie).with(csrf()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("CLUB_NOT_FOUND"));
        mvc.perform(json(put(API + "/matches/999"), "{\"enabled\":true}").cookie(cookie).with(csrf()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("FIXTURE_NOT_FOUND"));
    }

    @Test
    void limitsOf20ClubsAnd50Matches() throws Exception {
        for (int club = 10; club < 31; club++) {
            jdbc.update("INSERT INTO clubs (id, name) VALUES (?, ?)", club, "Club " + club);
            fixture(1000 + club, club, HOME, "SCHEDULED", "2027-01-02", "2027-01-02T15:00:00Z");
        }
        for (int i = 0; i < 51; i++) fixture(2000 + i, OTHER, FOURTH, "SCHEDULED", "2027-02-01", "2027-02-01T15:00:00Z");
        pushLimiterTime.addAndGet(Duration.ofHours(1).toNanos());
        Cookie cookie = newCookie();
        for (int club = 10; club < 30; club++) {
            mvc.perform(put(API + "/follows/" + club).cookie(cookie).with(csrf())).andExpect(status().isNoContent());
        }
        mvc.perform(put(API + "/follows/30").cookie(cookie).with(csrf()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FOLLOW_LIMIT"));
        mvc.perform(put(API + "/follows/10").cookie(cookie).with(csrf())).andExpect(status().isNoContent());
        pushLimiterTime.addAndGet(Duration.ofHours(1).toNanos());
        for (int i = 0; i < 50; i++) {
            mvc.perform(json(put(API + "/matches/" + (2000 + i)), "{\"enabled\":true}").cookie(cookie).with(csrf()))
                    .andExpect(status().isNoContent());
        }
        pushLimiterTime.addAndGet(Duration.ofHours(1).toNanos());
        mvc.perform(json(put(API + "/matches/2050"), "{\"enabled\":true}").cookie(cookie).with(csrf()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MATCH_LIMIT"));
        jdbc.update("UPDATE fixtures SET status = 'FINISHED' WHERE id = 2000");
        mvc.perform(json(put(API + "/matches/2050"), "{\"enabled\":true}").cookie(cookie).with(csrf()))
                .andExpect(status().isNoContent());
    }

    @Test
    void corsAllowsPutAndDeleteFromTheSite() throws Exception {
        for (String method : List.of("PUT", "DELETE", "POST")) {
            mvc.perform(options(API + "/follows/1")
                            .header("Origin", "https://prismaxi.vercel.app")
                            .header("Access-Control-Request-Method", method)
                            .header("Access-Control-Request-Headers", "content-type,x-csrf-token"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Access-Control-Allow-Origin", "https://prismaxi.vercel.app"))
                    .andExpect(header().string("Access-Control-Allow-Methods", containsString(method)))
                    .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
        }
        mvc.perform(options(API + "/follows/1")
                        .header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "PUT"))
                .andExpect(status().isForbidden());
    }

    @Test
    void writesAreLimitedTo60Per10MinutesPerIp() throws Exception {
        Cookie cookie = newCookie();
        for (int i = 0; i < 60; i++) {
            mvc.perform(put(API + "/follows/" + HOME).cookie(cookie).with(csrf())).andExpect(status().isNoContent());
        }
        mvc.perform(put(API + "/follows/" + HOME).cookie(cookie).with(csrf()))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("PUSH_RATE_LIMITED"));
        pushLimiterTime.addAndGet(Duration.ofMinutes(10).toNanos());
        mvc.perform(put(API + "/follows/" + HOME).cookie(cookie).with(csrf())).andExpect(status().isNoContent());
    }

    @Test
    void testNotificationGoesOnlyToThisDeviceThreeTimesPerHour(CapturedOutput output) throws Exception {
        Cookie cookie = newCookie();
        mvc.perform(post(API + "/test").cookie(cookie).with(csrf()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SUBSCRIPTION_REQUIRED"));
        subscribe(cookie, server.endpoint("me"));
        follow(device("someoneElse", server.endpoint("else")), HOME);
        for (int i = 0; i < 3; i++) {
            mvc.perform(post(API + "/test").cookie(cookie).with(csrf()))
                    .andExpect(status().isAccepted()).andExpect(jsonPath("$.queued").value(true));
        }
        mvc.perform(post(API + "/test").cookie(cookie).with(csrf())).andExpect(status().isTooManyRequests());
        assertEquals(3, sender.drain(Duration.ofSeconds(10)));
        assertEquals(3, server.hits("me"));
        assertEquals(0, server.hits("else"));
        assertEquals(3, deliveries("TEST"));

        String log = output.getOut();
        assertFalse(log.contains(server.endpoint("me")), "endpoints are never logged");
        assertFalse(log.contains(cookie.getValue()), "cookies are never logged");
        assertFalse(log.contains(AUTH_KEY), "keys are never logged");
    }
}
