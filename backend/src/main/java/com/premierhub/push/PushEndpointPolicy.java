package com.premierhub.push;

import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * SSRF guard for push subscription endpoints. The server only ever POSTs to official browser push
 * services: https, default port, no user info, and a host on the allowlist below. Everything else,
 * including IP literals, localhost and look-alike domains, is rejected. Redirects are never followed.
 */
@Component
public class PushEndpointPolicy {
    static final int MAX_LENGTH = 1024;
    /** Exact hosts. */
    private static final List<String> HOSTS = List.of(
            "fcm.googleapis.com",                 // Chrome, Android, Opera, Samsung Internet
            "updates.push.services.mozilla.com",  // Firefox
            "web.push.apple.com"                  // Safari (macOS, iOS/iPadOS home-screen apps)
    );
    /** Host suffixes (subdomains only; the bare suffix itself is not a push service). */
    private static final List<String> SUFFIXES = List.of(
            ".push.apple.com",                    // Safari regional hosts
            ".notify.windows.com"                 // Edge (Windows Push Notification Services)
    );

    /** The parsed endpoint when allowed. */
    public Optional<URI> parse(String endpoint) {
        if (endpoint == null || endpoint.isEmpty() || endpoint.length() > MAX_LENGTH) return Optional.empty();
        URI uri;
        try {
            uri = new URI(endpoint);
        } catch (URISyntaxException invalid) {
            return Optional.empty();
        }
        return allowed(uri) ? Optional.of(uri) : Optional.empty();
    }

    protected boolean allowed(URI uri) {
        if (!uri.isAbsolute() || uri.isOpaque()) return false;
        if (!"https".equals(uri.getScheme())) return false;
        if (uri.getRawUserInfo() != null || uri.getRawFragment() != null) return false;
        if (uri.getPort() != -1 && uri.getPort() != 443) return false;
        String host = uri.getHost();
        if (host == null || !host.matches("[A-Za-z0-9.-]+") || host.endsWith(".")) return false;
        host = host.toLowerCase(Locale.ROOT);
        if (HOSTS.contains(host)) return true;
        for (String suffix : SUFFIXES) {
            if (host.endsWith(suffix) && host.length() > suffix.length()
                    && host.substring(0, host.length() - suffix.length()).matches("[a-z0-9-]+(\\.[a-z0-9-]+)*")) {
                return true;
            }
        }
        return false;
    }
}
