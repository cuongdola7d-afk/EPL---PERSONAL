package com.premierhub.fanrating;

import com.premierhub.accounts.AccountService;
import com.premierhub.accounts.AuthClientIpResolver;
import com.premierhub.accounts.AuthRateLimitException;
import com.premierhub.accounts.AuthRateLimiter;
import com.premierhub.fanrating.FanRatingData.BallotRequest;
import com.premierhub.fanrating.FanRatingData.ClubView;
import com.premierhub.fanrating.FanRatingData.GapsView;
import com.premierhub.fanrating.FanRatingData.MatchView;
import com.premierhub.fanrating.FanRatingData.Rater;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * "Fan chấm điểm". Always registered: when the flag is off, the match endpoint answers 200 with
 * enabled=false (never 401/404, which once caused a login redirect loop on the Minigame page).
 * Guests need no session to read; POST still requires CSRF like registration/login.
 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping("/api/fan-ratings")
public class FanRatingController {
    private final FanRatingService service;
    private final AccountService accounts;
    private final GuestKeys guestKeys;
    private final AuthRateLimiter limits;
    private final AuthClientIpResolver clientIps;

    public FanRatingController(FanRatingService service, AccountService accounts, GuestKeys guestKeys,
                               AuthRateLimiter limits, AuthClientIpResolver clientIps) {
        this.service = service;
        this.accounts = accounts;
        this.guestKeys = guestKeys;
        this.limits = limits;
        this.clientIps = clientIps;
    }

    @GetMapping("/matches/{fixtureId}")
    public ResponseEntity<MatchView> match(@PathVariable int fixtureId, Authentication auth,
                                           HttpServletRequest request, HttpServletResponse response) {
        Rater rater = rater(auth, request);
        MatchView view = service.match(fixtureId, rater);
        // A guest gets its cookie while reading an OPEN match, before any POST: parallel or retried
        // POSTs then share one key and the unique key keeps a single ballot. No database write here.
        if (view.enabled() && view.state() == FanRatingData.State.OPEN
                && rater.accountId() == null && rater.guestKey() == null) {
            guestKeys.issue(response);
        }
        return noStore(200, view);
    }

    @PostMapping("/matches/{fixtureId}/clubs/{clubId}/ballot")
    public ResponseEntity<ClubView> lock(@PathVariable int fixtureId, @PathVariable int clubId,
                                         @RequestBody(required = false) BallotRequest body, Authentication auth,
                                         HttpServletRequest request) {
        if (!service.enabled()) throw new FanRatingException(409, "FAN_RATING_DISABLED");
        limits.fanRating(clientIps.resolve(request));
        ClubView club = service.submit(fixtureId, clubId, body, rater(auth, request));
        return noStore(201, club);
    }

    @GetMapping("/rounds/{gameweek}/gaps")
    public ResponseEntity<GapsView> gaps(@PathVariable int gameweek) {
        return noStore(200, service.gaps(gameweek));
    }

    /** The account always comes from the session, never from a client-supplied id. */
    private Rater rater(Authentication auth, HttpServletRequest request) {
        if (!service.enabled()) return new Rater(null, null);
        boolean signedIn = auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken);
        Long accountId = signedIn ? accounts.current(auth.getName()).id() : null;
        Rater rater = new Rater(accountId, guestKeys.current(request).orElse(null));
        service.linkGuest(rater);
        return rater;
    }

    private static <T> ResponseEntity<T> noStore(int status, T body) {
        return ResponseEntity.status(status).header("Cache-Control", "no-store").body(body);
    }

    @ExceptionHandler(FanRatingException.class)
    ResponseEntity<Map<String, Object>> rule(FanRatingException failure) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", failure.code());
        body.put("message", FanRatingException.message(failure.code()));
        if (failure.club() != null) body.put("club", failure.club());
        return noStore(failure.status(), body);
    }

    @ExceptionHandler(AuthRateLimitException.class)
    ResponseEntity<Map<String, Object>> rateLimited(AuthRateLimitException failure) {
        long seconds = failure.retryAfterSeconds();
        return ResponseEntity.status(429).header("Retry-After", Long.toString(seconds))
                .header("Cache-Control", "no-store")
                .body(Map.of("code", "FAN_RATING_RATE_LIMITED",
                        "message", "Bạn gửi quá nhiều lần. Vui lòng thử lại sau " + seconds + " giây.",
                        "retryAfterSeconds", seconds));
    }

    @ExceptionHandler({
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.http.converter.HttpMessageNotReadableException.class
    })
    ResponseEntity<Map<String, Object>> inputError() {
        return noStore(400, Map.of("code", "FAN_RATING_INPUT", "message", FanRatingException.message("FAN_RATING_INPUT")));
    }
}
