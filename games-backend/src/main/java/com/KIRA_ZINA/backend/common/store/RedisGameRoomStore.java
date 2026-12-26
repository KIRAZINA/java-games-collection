package com.KIRA_ZINA.backend.common.store;

import com.KIRA_ZINA.backend.common.GameRoom;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Redis-backed {@link GameRoomStore}.
 *
 * <p>Key schema (all TTLs refreshed on write):
 * <ul>
 *   <li>{@code games:rooms:ids} — Set of active {@code roomId}s (avoids {@code KEYS *})</li>
 *   <li>{@code games:room:{roomId}} — JSON {@link GameRoomSnapshot} (TTL 2h / 5m empty / 10m solo)</li>
 *   <li>{@code games:player:{playerId}:room} — String {@code roomId} (TTL 2h)</li>
 *   <li>{@code games:room:{roomId}:sessions} — Hash {@code playerId -> sessionId} (TTL 2h)</li>
 *   <li>{@code games:session:{sessionId}:room} — String {@code roomId} reverse index (TTL 2h)</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(name = "games.storage", havingValue = "redis")
public class RedisGameRoomStore implements GameRoomStore {

    private static final Logger log = LoggerFactory.getLogger(RedisGameRoomStore.class);

    public static final String ROOM_IDS_KEY = "games:rooms:ids";
    public static final String ROOM_KEY_PREFIX = "games:room:";
    public static final String PLAYER_ROOM_PREFIX = "games:player:";
    public static final String PLAYER_ROOM_SUFFIX = ":room";
    public static final String ROOM_SESSIONS_SUFFIX = ":sessions";
    public static final String SESSION_ROOM_PREFIX = "games:session:";
    public static final String SESSION_ROOM_SUFFIX = ":room";

    public static final Duration ROOM_TTL = Duration.ofHours(2);
    public static final Duration EMPTY_ROOM_TTL = Duration.ofMinutes(5);
    public static final Duration SOLO_ROOM_TTL = Duration.ofMinutes(10);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RedisGameRoomStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public static String roomKey(String roomId) {
        return ROOM_KEY_PREFIX + roomId;
    }

    public static String playerRoomKey(String playerId) {
        return PLAYER_ROOM_PREFIX + playerId + PLAYER_ROOM_SUFFIX;
    }

    public static String roomSessionsKey(String roomId) {
        return ROOM_KEY_PREFIX + roomId + ROOM_SESSIONS_SUFFIX;
    }

    public static String sessionRoomKey(String sessionId) {
        return SESSION_ROOM_PREFIX + sessionId + SESSION_ROOM_SUFFIX;
    }

    @Override
    public void save(GameRoom room) {
        if (room == null) return;
        GameRoomSnapshot snapshot = room.toSnapshot();
        Duration ttl = ttlFor(room);
        redisTemplate.opsForValue().set(roomKey(room.getRoomId()), serialize(snapshot), ttl);
        redisTemplate.opsForSet().add(ROOM_IDS_KEY, room.getRoomId());
    }

    @Override
    public Optional<GameRoom> findById(String roomId) {
        if (roomId == null || roomId.isBlank()) {
            return Optional.empty();
        }
        String raw = redisTemplate.opsForValue().get(roomKey(roomId));
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            GameRoomSnapshot snapshot = objectMapper.readValue(raw, GameRoomSnapshot.class);
            return Optional.of(GameRoom.fromSnapshot(snapshot));
        } catch (Exception e) {
            log.warn("Failed to deserialize room snapshot for room {}", roomId, e);
            return Optional.empty();
        }
    }

    @Override
    public Collection<GameRoom> findAll() {
        Set<String> ids = redisTemplate.opsForSet().members(ROOM_IDS_KEY);
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyList();
        }
        List<GameRoom> result = new ArrayList<>();
        for (String id : ids) {
            Optional<GameRoom> room = findById(id);
            if (room.isPresent()) {
                result.add(room.get());
            } else {
                // Lazy prune expired roomId from index set
                redisTemplate.opsForSet().remove(ROOM_IDS_KEY, id);
            }
        }
        return result;
    }

    @Override
    public void deleteById(String roomId) {
        if (roomId == null || roomId.isBlank()) return;
        clearRoomSessions(roomId);
        redisTemplate.delete(roomKey(roomId));
        redisTemplate.opsForSet().remove(ROOM_IDS_KEY, roomId);
    }

    @Override
    public boolean exists(String roomId) {
        if (roomId == null || roomId.isBlank()) return false;
        return Boolean.TRUE.equals(redisTemplate.hasKey(roomKey(roomId)));
    }

    @Override
    public void putPlayerToRoom(String playerId, String roomId) {
        redisTemplate.opsForValue().set(playerRoomKey(playerId), roomId, ROOM_TTL);
    }

    @Override
    public String putPlayerToRoomIfAbsent(String playerId, String roomId) {
        String key = playerRoomKey(playerId);
        Boolean inserted = redisTemplate.opsForValue().setIfAbsent(key, roomId, ROOM_TTL);
        if (Boolean.TRUE.equals(inserted)) {
            return null;
        }
        return redisTemplate.opsForValue().get(key);
    }

    @Override
    public String getRoomForPlayer(String playerId) {
        if (playerId == null || playerId.isBlank()) return null;
        return redisTemplate.opsForValue().get(playerRoomKey(playerId));
    }

    @Override
    public void removePlayerFromRoom(String playerId) {
        if (playerId == null || playerId.isBlank()) return;
        redisTemplate.delete(playerRoomKey(playerId));
    }

    @Override
    public void removePlayerFromRoom(String playerId, String expectedRoomId) {
        if (playerId == null || expectedRoomId == null) return;
        String key = playerRoomKey(playerId);
        String current = redisTemplate.opsForValue().get(key);
        if (expectedRoomId.equals(current)) {
            redisTemplate.delete(key);
        }
    }

    @Override
    public void setPlayerSession(String roomId, String playerId, String sessionId) {
        String key = roomSessionsKey(roomId);
        HashOperations<String, Object, Object> hashOps = redisTemplate.opsForHash();
        Object oldSession = hashOps.get(key, playerId);
        if (oldSession != null && !oldSession.toString().equals(sessionId)) {
            removeSessionReverseIndexIfMatches(oldSession.toString(), roomId);
        }
        hashOps.put(key, playerId, sessionId);
        redisTemplate.expire(key, ROOM_TTL);
        redisTemplate.opsForValue().set(sessionRoomKey(sessionId), roomId, ROOM_TTL);
    }

    @Override
    public Map<String, String> getPlayerSessions(String roomId) {
        Map<Object, Object> entries = redisTemplate.opsForHash().entries(roomSessionsKey(roomId));
        if (entries == null || entries.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<Object, Object> entry : entries.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                result.put(entry.getKey().toString(), entry.getValue().toString());
            }
        }
        return result;
    }

    @Override
    public void removePlayerSession(String roomId, String playerId) {
        String key = roomSessionsKey(roomId);
        HashOperations<String, Object, Object> hashOps = redisTemplate.opsForHash();
        Object existing = hashOps.get(key, playerId);
        hashOps.delete(key, playerId);
        if (existing != null) {
            removeSessionReverseIndexIfMatches(existing.toString(), roomId);
        }
    }

    @Override
    public void clearRoomSessions(String roomId) {
        String key = roomSessionsKey(roomId);
        Map<Object, Object> entries = redisTemplate.opsForHash().entries(key);
        if (entries != null) {
            for (Object sessionId : entries.values()) {
                if (sessionId != null) {
                    removeSessionReverseIndexIfMatches(sessionId.toString(), roomId);
                }
            }
        }
        redisTemplate.delete(key);
    }

    @Override
    public String findRoomBySessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return null;
        return redisTemplate.opsForValue().get(sessionRoomKey(sessionId));
    }

    @Override
    public long countRooms() {
        Long size = redisTemplate.opsForSet().size(ROOM_IDS_KEY);
        return size != null ? size : 0L;
    }

    @Override
    public long countPlayers() {
        long count = 0;
        for (GameRoom room : findAll()) {
            count += room.getPlayerCount();
        }
        return count;
    }

    private void removeSessionReverseIndexIfMatches(String sessionId, String roomId) {
        String key = sessionRoomKey(sessionId);
        String current = redisTemplate.opsForValue().get(key);
        if (roomId.equals(current)) {
            redisTemplate.delete(key);
        }
    }

    private Duration ttlFor(GameRoom room) {
        if (room.getSettings().isSinglePlayer()) {
            return SOLO_ROOM_TTL;
        }
        boolean isEmpty = room.getPlayerCount() == 0 && room.getSpectatorCount() == 0;
        return isEmpty ? EMPTY_ROOM_TTL : ROOM_TTL;
    }

    private String serialize(GameRoomSnapshot snapshot) {
        try {
            return objectMapper.writeValueAsString(snapshot);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize GameRoomSnapshot for room " + snapshot.roomId(), e);
        }
    }
}
