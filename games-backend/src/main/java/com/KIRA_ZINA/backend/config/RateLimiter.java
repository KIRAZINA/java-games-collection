package com.KIRA_ZINA.backend.config;

/**
 * Per-client rate limiting strategy.
 * Default implementation is Bucket4j in-memory; Redis fixed-window activates
 * when {@code games.storage=redis}.
 */
public interface RateLimiter {
    boolean tryConsume(String clientIp);
}
