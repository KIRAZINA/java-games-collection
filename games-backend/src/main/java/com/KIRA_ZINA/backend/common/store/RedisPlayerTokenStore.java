package com.KIRA_ZINA.backend.common.store;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Redis-backed {@link PlayerTokenStore}.
 *
 * <p>Stores each room's tokens in a Redis Hash at
 * {@code games:room:{roomId}:tokens} (field = {@code playerId}, value = {@code token})
 * with TTL aligned to {@link #ROOM_TTL} (refreshed on write). A reverse lookup
 * key {@code games:player:{playerId}:token} supports O(1) cross-room player
 * token checks without running {@code KEYS}.
 */
@Component
@ConditionalOnProperty(name = "games.storage", havingValue = "redis")
public class RedisPlayerTokenStore implements PlayerTokenStore {

    public static final String ROOM_KEY_PREFIX = "games:room:";
    public static final String ROOM_KEY_SUFFIX = ":tokens";
    public static final String PLAYER_KEY_PREFIX = "games:player:";
    public static final String PLAYER_KEY_SUFFIX = ":token";
    public static final Duration ROOM_TTL = Duration.ofHours(2);

    private final StringRedisTemplate redisTemplate;

    public RedisPlayerTokenStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public static String roomKey(String roomId) {
        return ROOM_KEY_PREFIX + roomId + ROOM_KEY_SUFFIX;
    }

    public static String playerKey(String playerId) {
        return PLAYER_KEY_PREFIX + playerId + PLAYER_KEY_SUFFIX;
    }

    @Override
    public String get(String roomId, String playerId) {
        HashOperations<String, Object, Object> hashOps = redisTemplate.opsForHash();
        Object value = hashOps.get(roomKey(roomId), playerId);
        return value != null ? value.toString() : null;
    }

    @Override
    public String putIfAbsent(String roomId, String playerId, String token) {
        String key = roomKey(roomId);
        HashOperations<String, Object, Object> hashOps = redisTemplate.opsForHash();
        Boolean inserted = hashOps.putIfAbsent(key, playerId, token);
        redisTemplate.expire(key, ROOM_TTL);
        if (Boolean.TRUE.equals(inserted)) {
            redisTemplate.opsForValue().set(playerKey(playerId), token, ROOM_TTL);
            return token;
        }
        Object existing = hashOps.get(key, playerId);
        return existing != null ? existing.toString() : null;
    }

    @Override
    public void put(String roomId, String playerId, String token) {
        String key = roomKey(roomId);
        redisTemplate.opsForHash().put(key, playerId, token);
        redisTemplate.expire(key, ROOM_TTL);
        redisTemplate.opsForValue().set(playerKey(playerId), token, ROOM_TTL);
    }

    @Override
    public void removePlayer(String roomId, String playerId) {
        String key = roomKey(roomId);
        HashOperations<String, Object, Object> hashOps = redisTemplate.opsForHash();
        Object existing = hashOps.get(key, playerId);
        hashOps.delete(key, playerId);
        if (existing != null) {
            removeReverseKeyIfMatches(playerId, existing.toString());
        }
    }

    @Override
    public void removeRoom(String roomId) {
        String key = roomKey(roomId);
        Map<Object, Object> entries = redisTemplate.opsForHash().entries(key);
        if (entries != null) {
            for (Map.Entry<Object, Object> entry : entries.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    removeReverseKeyIfMatches(entry.getKey().toString(), entry.getValue().toString());
                }
            }
        }
        redisTemplate.delete(key);
    }

    @Override
    public boolean containsToken(String roomId, String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        List<Object> values = redisTemplate.opsForHash().values(roomKey(roomId));
        return values != null && values.stream().anyMatch(v -> v != null && token.equals(v.toString()));
    }

    @Override
    public boolean containsTokenForPlayer(String playerId, String token) {
        if (playerId == null || token == null || token.isBlank()) {
            return false;
        }
        String stored = redisTemplate.opsForValue().get(playerKey(playerId));
        return token.equals(stored);
    }

    private void removeReverseKeyIfMatches(String playerId, String token) {
        ValueOperations<String, String> valueOps = redisTemplate.opsForValue();
        String pk = playerKey(playerId);
        String current = valueOps.get(pk);
        if (token.equals(current)) {
            redisTemplate.delete(pk);
        }
    }
}
