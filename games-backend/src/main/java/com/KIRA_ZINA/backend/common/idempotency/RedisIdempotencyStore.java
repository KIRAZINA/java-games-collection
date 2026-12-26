package com.KIRA_ZINA.backend.common.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Redis-backed {@link IdempotencyStore}.
 *
 * <p>Each reservation is JSON-serialized and stored at
 * {@code games:idemp:{fullKey}} with TTL matching
 * {@link IdempotencyService#TTL_MS} (10 minutes).
 */
@Component
@ConditionalOnProperty(name = "games.storage", havingValue = "redis")
public class RedisIdempotencyStore implements IdempotencyStore {

    private static final Logger log = LoggerFactory.getLogger(RedisIdempotencyStore.class);
    public static final String KEY_PREFIX = "games:idemp:";
    public static final Duration ENTRY_TTL = Duration.ofMillis(IdempotencyService.TTL_MS);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RedisIdempotencyStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public static String redisKey(String fullKey) {
        return KEY_PREFIX + fullKey;
    }

    @Override
    public IdempotencyService.Reservation get(String fullKey) {
        String raw = redisTemplate.opsForValue().get(redisKey(fullKey));
        return deserialize(fullKey, raw);
    }

    @Override
    public IdempotencyService.Reservation putIfAbsent(String fullKey, IdempotencyService.Reservation reservation) {
        String key = redisKey(fullKey);
        String json = serialize(reservation);
        Boolean inserted = redisTemplate.opsForValue().setIfAbsent(key, json, ENTRY_TTL);
        if (Boolean.TRUE.equals(inserted)) {
            return null;
        }
        String existing = redisTemplate.opsForValue().get(key);
        return deserialize(fullKey, existing);
    }

    @Override
    public void put(String fullKey, IdempotencyService.Reservation reservation) {
        redisTemplate.opsForValue().set(redisKey(fullKey), serialize(reservation), ENTRY_TTL);
    }

    @Override
    public void remove(String fullKey) {
        redisTemplate.delete(redisKey(fullKey));
    }

    private String serialize(IdempotencyService.Reservation reservation) {
        try {
            return objectMapper.writeValueAsString(reservation);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize idempotency reservation", e);
        }
    }

    private IdempotencyService.Reservation deserialize(String fullKey, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(raw, IdempotencyService.Reservation.class);
        } catch (Exception e) {
            log.warn("Failed to deserialize idempotency reservation for key {}", fullKey, e);
            return null;
        }
    }
}
