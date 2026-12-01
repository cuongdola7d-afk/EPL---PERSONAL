package com.premierhub.minigame.grid;

import com.premierhub.accounts.AccountService;
import com.premierhub.minigame.grid.GridData.GuessResultView;
import com.premierhub.minigame.grid.GridData.InfoView;
import com.premierhub.minigame.grid.GridData.StatsView;
import com.premierhub.minigame.grid.GridData.TodayView;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/api/minigame/grid")
@ConditionalOnProperty(name = "premierhub.grid.enabled", havingValue = "true")
public class GridController {
    public record GuessRequest(Integer playerId) { }

    private final GridService service;
    private final AccountService accounts;

    public GridController(GridService service, AccountService accounts) {
        this.service = service;
        this.accounts = accounts;
    }

    @GetMapping("/info")
    public ResponseEntity<InfoView> info() {
        var timed = service.infoTimed();
        return ResponseEntity.ok()
                .header("Cache-Control", "public, max-age=30")
                .header("Server-Timing", timed.serverTiming())
                .body(timed.view());
    }

    @GetMapping("/today")
    public ResponseEntity<TodayView> today(
            Authentication auth,
            @RequestHeader(value = "X-PrismaXI-Account-ID", required = false) Long expected) {
        return noStore(service.today(owner(auth, expected)));
    }

    @PostMapping("/today/guesses")
    public ResponseEntity<GuessResultView> guess(
            Authentication auth,
            @RequestHeader(value = "X-PrismaXI-Account-ID", required = false) Long expected,
            @RequestBody(required = false) GuessRequest body) {
        Integer playerId = body == null ? null : body.playerId();
        var timed = service.submitGuessTimed(owner(auth, expected), playerId);
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .header("Server-Timing", timed.serverTiming())
                .body(timed.view());
    }

    @PostMapping("/today/give-up")
    public ResponseEntity<TodayView> giveUp(
            Authentication auth,
            @RequestHeader(value = "X-PrismaXI-Account-ID", required = false) Long expected) {
        return noStore(service.giveUp(owner(auth, expected)));
    }

    @GetMapping("/stats")
    public ResponseEntity<StatsView> stats(
            Authentication auth,
            @RequestHeader(value = "X-PrismaXI-Account-ID", required = false) Long expected) {
        return noStore(service.stats(owner(auth, expected)));
    }

    private long owner(Authentication auth, Long expected) {
        long actual = accounts.current(auth.getName()).id();
        if (expected != null && actual != expected) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "SESSION_CHANGED");
        }
        return actual;
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(body);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> error(ResponseStatusException failure) {
        String code = failure.getReason() == null ? "GRID_INPUT" : failure.getReason();
        return ResponseEntity.status(failure.getStatusCode())
                .header("Cache-Control", "no-store")
                .body(Map.of("code", code, "message", GridService.message(code)));
    }

    @ExceptionHandler({
            org.springframework.web.bind.MethodArgumentNotValidException.class,
            org.springframework.web.bind.MissingRequestHeaderException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.http.converter.HttpMessageNotReadableException.class
    })
    ResponseEntity<Map<String, String>> inputError() {
        return ResponseEntity.badRequest()
                .header("Cache-Control", "no-store")
                .body(Map.of("code", "GRID_INPUT", "message", "Thiếu hoặc sai dữ liệu yêu cầu."));
    }
}
