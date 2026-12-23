package com.premierhub.push;

import com.premierhub.accounts.AuthClientIpResolver;
import com.premierhub.accounts.AuthRateLimitException;
import com.premierhub.accounts.AuthRateLimiter;
import com.premierhub.push.PushService.BellRequest;
import com.premierhub.push.PushService.ConfigView;
import com.premierhub.push.PushService.MeView;
import com.premierhub.push.PushService.InboxView;
import com.premierhub.push.PushService.PreferencesRequest;
import com.premierhub.push.PushService.SeenRequest;
import com.premierhub.push.PushService.SubscriptionRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Web Push API. Always registered: with the flag off, /config and /me answer 200 with enabled=false.
 * No login needed; a device is its own HttpOnly cookie, issued only by GET /me (never by a write).
 * Writes need CSRF, go through the proxy gate and are rate limited per verified client IP.
 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping("/api/push")
public class PushController {
    private final PushService service;
    private final PushDeviceKeys deviceKeys;
    private final AuthRateLimiter limits;
    private final AuthClientIpResolver clientIps;

    public PushController(PushService service, PushDeviceKeys deviceKeys, AuthRateLimiter limits,
                          AuthClientIpResolver clientIps) {
        this.service = service;
        this.deviceKeys = deviceKeys;
        this.limits = limits;
        this.clientIps = clientIps;
    }

    @GetMapping("/config")
    public ResponseEntity<ConfigView> config() {
        return noStore(200, service.config());
    }

    @GetMapping("/me")
    public ResponseEntity<MeView> me(HttpServletRequest request, HttpServletResponse response) {
        if (!service.enabled()) return noStore(200, MeView.disabled());
        Optional<String> cookie = deviceKeys.current(request);
        if (cookie.isEmpty()) deviceKeys.issue(response); // no database write until the first PUT
        return noStore(200, service.me(cookie));
    }

    /** This device's notifications; no device cookie (or push off) is an empty inbox, never an error. */
    @GetMapping("/inbox")
    public ResponseEntity<InboxView> inbox(HttpServletRequest request) {
        return noStore(200, service.inbox(deviceKeys.current(request)));
    }

    /** Read up to the newest notification the browser has; without a device cookie nothing to mark (204). */
    @PostMapping("/inbox/seen")
    public ResponseEntity<Void> seen(@RequestBody SeenRequest body, HttpServletRequest request) {
        if (!service.enabled()) throw new PushException(409, "PUSH_DISABLED");
        limits.push(clientIps.resolve(request));
        service.seen(deviceKeys.current(request), body);
        return noContent();
    }

    @PutMapping("/subscription")
    public ResponseEntity<Void> subscribe(@RequestBody SubscriptionRequest body, HttpServletRequest request) {
        service.subscribe(writer(request), body);
        return noContent();
    }

    @DeleteMapping("/subscription")
    public ResponseEntity<Void> unsubscribe(HttpServletRequest request) {
        service.unsubscribe(writer(request));
        return noContent();
    }

    @PutMapping("/follows/{clubId}")
    public ResponseEntity<Void> follow(@PathVariable int clubId, HttpServletRequest request) {
        service.follow(writer(request), clubId);
        return noContent();
    }

    @DeleteMapping("/follows/{clubId}")
    public ResponseEntity<Void> unfollow(@PathVariable int clubId, HttpServletRequest request) {
        service.unfollow(writer(request), clubId);
        return noContent();
    }

    @PutMapping("/matches/{fixtureId}")
    public ResponseEntity<Void> bell(@PathVariable int fixtureId, @RequestBody BellRequest body,
                                     HttpServletRequest request) {
        service.bell(writer(request), fixtureId, body);
        return noContent();
    }

    @DeleteMapping("/matches/{fixtureId}")
    public ResponseEntity<Void> clearBell(@PathVariable int fixtureId, HttpServletRequest request) {
        service.clearBell(writer(request), fixtureId);
        return noContent();
    }

    @PutMapping("/preferences")
    public ResponseEntity<Void> preferences(@RequestBody PreferencesRequest body, HttpServletRequest request) {
        service.preferences(writer(request), body);
        return noContent();
    }

    @PostMapping("/test")
    public ResponseEntity<Map<String, Object>> test(HttpServletRequest request) {
        service.test(writer(request));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("queued", true);
        return noStore(202, body);
    }

    /** Common gate of every write: flag on, per-IP limit, then the device cookie. */
    private String writer(HttpServletRequest request) {
        if (!service.enabled()) throw new PushException(409, "PUSH_DISABLED");
        limits.push(clientIps.resolve(request));
        return deviceKeys.current(request).orElseThrow(() -> new PushException(409, "DEVICE_COOKIE_REQUIRED"));
    }

    private static <T> ResponseEntity<T> noStore(int status, T body) {
        return ResponseEntity.status(status).header("Cache-Control", "no-store").body(body);
    }

    private static ResponseEntity<Void> noContent() {
        return ResponseEntity.noContent().header("Cache-Control", "no-store").build();
    }

    @ExceptionHandler(PushException.class)
    ResponseEntity<Map<String, Object>> rule(PushException failure) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", failure.code());
        body.put("message", PushException.message(failure.code()));
        return noStore(failure.status(), body);
    }

    @ExceptionHandler(AuthRateLimitException.class)
    ResponseEntity<Map<String, Object>> rateLimited(AuthRateLimitException failure) {
        long seconds = failure.retryAfterSeconds();
        return ResponseEntity.status(429).header("Retry-After", Long.toString(seconds))
                .header("Cache-Control", "no-store")
                .body(Map.of("code", "PUSH_RATE_LIMITED",
                        "message", "Bạn thao tác quá nhiều lần. Vui lòng thử lại sau " + seconds + " giây.",
                        "retryAfterSeconds", seconds));
    }

    @ExceptionHandler({
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.http.converter.HttpMessageNotReadableException.class
    })
    ResponseEntity<Map<String, Object>> inputError() {
        return noStore(400, Map.of("code", "PUSH_INPUT", "message", PushException.message("PUSH_INPUT")));
    }
}
