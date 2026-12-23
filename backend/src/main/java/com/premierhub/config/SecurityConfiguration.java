package com.premierhub.config;

import com.premierhub.accounts.GoogleOAuthSecurity;
import com.premierhub.accounts.AuthProxyFilter;
import com.premierhub.accounts.AuthProxySettings;
import com.premierhub.analytics.AccountActivityFilter;
import com.premierhub.analytics.AccountActivityService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.DelegatingSecurityContextRepository;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import java.util.List;

@Configuration
public class SecurityConfiguration {
    @Bean PasswordEncoder passwordEncoder() { return PasswordEncoderFactories.createDelegatingPasswordEncoder(); }

    @Bean HttpSessionCsrfTokenRepository csrfTokens() { return new HttpSessionCsrfTokenRepository(); }

    @Bean SecurityContextRepository securityContexts() {
        return new DelegatingSecurityContextRepository(new RequestAttributeSecurityContextRepository(), new HttpSessionSecurityContextRepository());
    }

    @Bean SessionAuthenticationStrategy sessionAuthentication(HttpSessionCsrfTokenRepository tokens) {
        return new CompositeSessionAuthenticationStrategy(List.of(new ChangeSessionIdAuthenticationStrategy(), new CsrfAuthenticationStrategy(tokens)));
    }

    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    SecurityFilterChain apiSecurity(HttpSecurity http, HttpSessionCsrfTokenRepository tokens, SecurityContextRepository contexts,
                                       SessionAuthenticationStrategy sessions, ObjectProvider<GoogleOAuthSecurity> google,
                                       ObjectProvider<AuthProxySettings> proxy,
                                       ObjectProvider<AccountActivityService> activityService) throws Exception {
        var proxySettings = proxy.getIfAvailable();
        if (proxySettings != null) http.addFilterBefore(new AuthProxyFilter(proxySettings), SecurityContextHolderFilter.class);
        var activity = activityService.getIfAvailable();
        if (activity != null) http.addFilterAfter(new AccountActivityFilter(activity), AuthorizationFilter.class);
        http
                .cors(Customizer.withDefaults())
                .csrf(csrf -> csrf.csrfTokenRepository(tokens)
                        // Public read/beacon endpoints that perform no authenticated user state mutation.
                        .ignoringRequestMatchers("/api/fantasy/2026/validate", "/api/analytics/pageview"))
                .securityContext(context -> context.securityContextRepository(contexts))
                .sessionManagement(session -> session.sessionAuthenticationStrategy(sessions))
                .requestCache(cache -> cache.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/auth/csrf", "/api/auth/register", "/api/auth/login").permitAll()
                        .requestMatchers("/api/auth/google/status", "/api/auth/google/start", "/api/auth/google/authorize/google", "/api/auth/google/callback").permitAll()
                        .requestMatchers("/api/auth/**").authenticated()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/fantasy/2026/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/fantasy/2026/me/**").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/minigame/2026/player-guess/info", "/api/minigame/2026/player-guess/leaderboard").permitAll()
                        .requestMatchers("/api/minigame/2026/player-guess/**").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/minigame/2026/wordle/info").permitAll()
                        .requestMatchers("/api/minigame/2026/wordle/**").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/minigame/grid/info").permitAll()
                        .requestMatchers("/api/minigame/grid/**").authenticated()
                        // Fan ratings: guests and accounts alike; POST still requires CSRF.
                        .requestMatchers(HttpMethod.GET, "/api/fan-ratings/matches/*", "/api/fan-ratings/rounds/*/gaps").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/fan-ratings/matches/*/clubs/*/ballot").permitAll()
                        // Web Push: no login, a device cookie instead; PUT/DELETE/POST still require CSRF.
                        .requestMatchers(HttpMethod.GET, "/api/push/config", "/api/push/me", "/api/push/inbox").permitAll()
                        .requestMatchers(HttpMethod.PUT, "/api/push/subscription", "/api/push/follows/*", "/api/push/matches/*", "/api/push/preferences").permitAll()
                        .requestMatchers(HttpMethod.DELETE, "/api/push/subscription", "/api/push/follows/*", "/api/push/matches/*").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/push/test", "/api/push/inbox/seen").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/fantasy/2026/gameweeks", "/api/fantasy/2026/gameweeks/*", "/api/fantasy/2026/gameweeks/*/players", "/api/fantasy/2026/leaderboard", "/api/fantasy/2026/latest-result-summary").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/clubs/**", "/api/players/**", "/api/matches/**", "/api/standings/**", "/api/fantasy/2026/team-of-week", "/api/fantasy/2026/worst-of-week", "/api/fantasy/2024/team-of-week", "/api/live/stream", "/api/live/test-stream", "/api/live/matches", "/actuator/health", "/actuator/info").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/fantasy/2026/validate", "/api/fantasy/2024/validate", "/api/analytics/pageview").permitAll()
                        .requestMatchers("/error").permitAll()
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, failure) -> jsonError(response, 401, "AUTH_REQUIRED", "Bạn cần đăng nhập."))
                        .accessDeniedHandler((request, response, failure) -> jsonError(response, 403, "ACCESS_DENIED", "Phiên hoặc mã CSRF không hợp lệ. Vui lòng thử lại.")))
                .logout(logout -> logout.logoutUrl("/api/auth/logout")
                        .invalidateHttpSession(true).clearAuthentication(true)
                        .logoutSuccessHandler((request, response, auth) -> response.setStatus(204)));
        var googleSecurity = google.getIfAvailable();
        if (googleSecurity != null) googleSecurity.configure(http);
        return http.build();
    }

    private static void jsonError(jakarta.servlet.http.HttpServletResponse response, int status, String code, String message) throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}");
    }
}
