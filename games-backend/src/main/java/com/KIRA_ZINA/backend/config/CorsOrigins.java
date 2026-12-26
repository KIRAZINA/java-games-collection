package com.KIRA_ZINA.backend.config;

import org.springframework.core.env.Environment;

import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Single source of truth for the browser origins allowed to call the backend.
 * Shared by the servlet CORS layer ({@link RateLimitFilter}) and the native
 * WebSocket/STOMP handshake ({@link WebSocketConfig}) so the two layers can
 * never drift apart.
 */
public final class CorsOrigins {

    private static final Set<String> DEFAULT_ORIGINS = Set.of(
            "http://localhost:5173",
            "http://localhost:3000"
    );

    private CorsOrigins() {
    }

    public static Set<String> resolve(Environment environment) {
        Set<String> allowed = new LinkedHashSet<>(DEFAULT_ORIGINS);
        // Prefer Spring's relaxed binding (handles GAMES_CORS_ALLOWED_ORIGINS,
        // games.cors.allowed-origins, and case variants); fall back to the raw
        // env var.
        String envOrigins = environment.getProperty("games.cors.allowed-origins");
        if (envOrigins == null || envOrigins.isEmpty()) {
            envOrigins = System.getenv("GAMES_CORS_ALLOWED_ORIGINS");
        }
        if (envOrigins != null && !envOrigins.isEmpty()) {
            for (String origin : envOrigins.split(",")) {
                String trimmed = origin.trim();
                if (!trimmed.isEmpty()) {
                    allowed.add(trimmed);
                }
            }
        }
        return Collections.unmodifiableSet(allowed);
    }

    public static String normalize(String origin) {
        try {
            URI uri = URI.create(origin);
            String scheme = uri.getScheme() != null ? uri.getScheme() : "http";
            String host = uri.getHost() != null ? uri.getHost() : origin;
            int port = uri.getPort();
            if (port == -1) port = ("https".equals(scheme)) ? 443 : 80;
            return scheme + "://" + host + (port == 443 || port == 80 ? "" : ":" + port);
        } catch (Exception e) {
            return origin.trim();
        }
    }

    public static boolean isAllowed(Set<String> allowedOrigins, String origin) {
        return origin != null && allowedOrigins.contains(normalize(origin));
    }
}
