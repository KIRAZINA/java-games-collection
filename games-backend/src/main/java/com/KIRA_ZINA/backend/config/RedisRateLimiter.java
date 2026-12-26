package com.KIRA_ZINA.backend.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.function.LongSupplier;

/**
 * Distributed fixed-window rate limiter backed by Redis {@code INCR} + {@code EXPIRE}.
 * Key format: {@code games:ratelimit:{ip}:{windowEpoch}}.
 * Fails open with a warning log if Redis is momentarily unavailable.
 */
@Component
@ConditionalOnProperty(name = "games.storage", havingValue = "redis")
public class RedisRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);
    public static final String KEY_PREFIX = "games:ratelimit:";
    public static final long DEFAULT_MAX_REQUESTS = 200L;
    public static final long DEFAULT_WINDOW_SECONDS = 60L;

    private final StringRedisTemplate redisTemplate;
    private final long maxRequests;
    private final long windowSeconds;
    private final LongSupplier epochSecondsSupplier;

    @Autowired
    public RedisRateLimiter(StringRedisTemplate redisTemplate, Environment environment) {
        this(
                redisTemplate,
                environment.getProperty("games.rate-limit.redis.max-requests", Long.class, DEFAULT_MAX_REQUESTS),
                environment.getProperty("games.rate-limit.redis.window-seconds", Long.class, DEFAULT_WINDOW_SECONDS),
                () -> Instant.now().getEpochSecond()
        );
    }

    public RedisRateLimiter(StringRedisTemplate redisTemplate,
                            long maxRequests,
                            long windowSeconds,
                            LongSupplier epochSecondsSupplier) {
        this.redisTemplate = redisTemplate;
        this.maxRequests = maxRequests;
        this.windowSeconds = windowSeconds;
        this.epochSecondsSupplier = epochSecondsSupplier;
    }

    @Override
    public boolean tryConsume(String clientIp) {
        long windowEpoch = epochSecondsSupplier.getAsLong() / windowSeconds;
        String key = KEY_PREFIX + clientIp + ":" + windowEpoch;
        try {
            Long count = redisTemplate.opsForValue().increment(key);
            if (count == null) {
                return true;
            }
            if (count == 1L) {
                redisTemplate.expire(key, Duration.ofSeconds(windowSeconds));
            }
            return count <= maxRequests;
        } catch (Exception e) {
            log.warn("Redis rate limiter unavailable for key {}; failing open", key, e);
            return true;
        }
    }
}
