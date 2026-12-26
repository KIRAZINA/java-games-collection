package com.KIRA_ZINA.backend.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class RateLimitFilter extends OncePerRequestFilter {

    /**
     * DEFAULT only for games.rate-limit.max-cache-entries; the effective value is
     * the instance field maxCacheEntries (property-overridable, see constructor).
     */
    private static final int MAX_CACHE_ENTRIES = InMemoryRateLimiter.DEFAULT_MAX_CACHE_ENTRIES;
    /**
     * DEFAULT only for games.rate-limit.bucket-idle-ms; the effective value is
     * the instance field bucketIdleMs (property-overridable, see constructor).
     */
    private static final long BUCKET_IDLE_MS = InMemoryRateLimiter.DEFAULT_BUCKET_IDLE_MS;

    private final RateLimiter rateLimiter;
    private final Set<String> allowedOrigins = new HashSet<>();
    private final boolean trustXFF;
    private final int maxCacheEntries;
    private final long bucketIdleMs;

    public RateLimitFilter(Environment environment) {
        this(environment, new InMemoryRateLimiter(environment));
    }

    @Autowired
    public RateLimitFilter(Environment environment, RateLimiter rateLimiter) {
        // Step 6g F: shared with WebSocketConfig via CorsOrigins so the HTTP
        // CORS list (relaxed binding + localhost defaults) never drifts from
        // the WebSocket handshake allow-list.
        this.allowedOrigins.addAll(CorsOrigins.resolve(environment));
        this.trustXFF = "true".equalsIgnoreCase(
                System.getProperty("games.rate-limit.trust-forwarded-for",
                        environment.getProperty("games.rate-limit.trust-forwarded-for", "false")));
        this.maxCacheEntries = environment.getProperty(
                "games.rate-limit.max-cache-entries", Integer.class, MAX_CACHE_ENTRIES);
        this.bucketIdleMs = environment.getProperty(
                "games.rate-limit.bucket-idle-ms", Long.class, BUCKET_IDLE_MS);
        this.rateLimiter = rateLimiter != null ? rateLimiter : new InMemoryRateLimiter(environment);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String origin = request.getHeader("Origin");
        boolean allowedOrigin = CorsOrigins.isAllowed(allowedOrigins, origin);

        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            if (allowedOrigin && origin != null) {
                response.setHeader("Access-Control-Allow-Origin", origin);
                response.setHeader("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS, PATCH");
                response.setHeader("Access-Control-Allow-Headers", "Authorization, Content-Type, Origin, Accept, X-Requested-With, Idempotency-Key, X-Player-Token, X-Request-Id");
                response.setHeader("Access-Control-Allow-Credentials", "true");
                response.setHeader("Access-Control-Max-Age", "600");
                response.setStatus(HttpServletResponse.SC_OK);
            } else {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                response.getWriter().write("{\"error\":\"CORS origin not allowed\"}");
            }
            return;
        }

        if (allowedOrigin && origin != null) {
            response.setHeader("Access-Control-Allow-Origin", origin);
            response.setHeader("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS, PATCH");
            response.setHeader("Access-Control-Allow-Headers", "Authorization, Content-Type, Origin, Accept, X-Requested-With, Idempotency-Key, X-Player-Token, X-Request-Id");
            response.setHeader("Access-Control-Allow-Credentials", "true");
        }

        // Liveness/readiness probes must never be rate limited: bypass before
        // any bucket is created or consumed for this request.
        String path = request.getRequestURI();
        if (path != null && path.startsWith("/actuator/health")) {
            filterChain.doFilter(request, response);
            return;
        }

        if ("GET".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        String ip = resolveIP(request);
        if (rateLimiter.tryConsume(ip)) {
            filterChain.doFilter(request, response);
        } else {
            response.setStatus(429);
            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write("{\"message\":\"Too many requests\"}");
        }
    }

    private String resolveIP(HttpServletRequest request) {
        if (trustXFF) {
            String xff = request.getHeader("X-Forwarded-For");
            if (xff != null && !xff.trim().isEmpty()) {
                String[] hops = xff.split(",");
                // When TRUE, use only the rightmost hop (added by our trusted proxy)
                String rightmost = hops[hops.length - 1].trim();
                return rightmost.isEmpty() ? request.getRemoteAddr() : rightmost;
            }
        } else {
            // When FALSE, ignore X-Forwarded-For entirely
            return request.getRemoteAddr();
        }
        return request.getRemoteAddr();
    }
}
