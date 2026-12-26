package com.KIRA_ZINA.backend.config;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.Refill;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(name = "games.storage", havingValue = "in-memory", matchIfMissing = true)
public class InMemoryRateLimiter implements RateLimiter {

    public static final int DEFAULT_MAX_CACHE_ENTRIES = 10_000;
    public static final long DEFAULT_BUCKET_IDLE_MS = 5 * 60 * 1000L; // 5 minutes

    private final Map<String, BucketEntry> cache = new ConcurrentHashMap<>();
    private final int maxCacheEntries;
    private final long bucketIdleMs;

    public InMemoryRateLimiter(Environment environment) {
        this.maxCacheEntries = environment.getProperty(
                "games.rate-limit.max-cache-entries", Integer.class, DEFAULT_MAX_CACHE_ENTRIES);
        this.bucketIdleMs = environment.getProperty(
                "games.rate-limit.bucket-idle-ms", Long.class, DEFAULT_BUCKET_IDLE_MS);
    }

    private static class BucketEntry {
        final Bucket bucket;
        long lastAccessed;
        BucketEntry(Bucket bucket) {
            this.bucket = bucket;
            this.lastAccessed = System.currentTimeMillis();
        }
    }

    private Bucket createNewBucket() {
        Refill refill = Refill.intervally(30, Duration.ofSeconds(10));
        Bandwidth limit = Bandwidth.classic(200, refill);
        return Bucket.builder().addLimit(limit).build();
    }

    @Override
    public boolean tryConsume(String clientIp) {
        if (cache.size() >= maxCacheEntries) {
            evictOldestIdle();
        }
        BucketEntry entry = cache.compute(clientIp, (k, v) -> {
            if (v == null) return new BucketEntry(createNewBucket());
            v.lastAccessed = System.currentTimeMillis();
            return v;
        });
        return entry.bucket.tryConsume(1);
    }

    private void evictOldestIdle() {
        long now = System.currentTimeMillis();
        cache.entrySet().removeIf(e -> (now - e.getValue().lastAccessed) > bucketIdleMs);
        if (cache.size() >= maxCacheEntries) {
            Optional<Map.Entry<String, BucketEntry>> oldest = cache.entrySet().stream()
                    .min(Comparator.comparingLong(e -> e.getValue().lastAccessed));
            oldest.ifPresent(e -> cache.remove(e.getKey()));
        }
    }
}
