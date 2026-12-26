package com.KIRA_ZINA.backend.minesweeper.service;

import com.KIRA_ZINA.backend.minesweeper.domain.MinesweeperPersistenceSnapshot;
import com.KIRA_ZINA.backend.minesweeper.domain.MinesweeperSession;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
@ConditionalOnProperty(name = "games.storage", havingValue = "redis")
public class RedisMinesweeperSessionStore implements MinesweeperSessionStore {

    private static final Logger log = LoggerFactory.getLogger(RedisMinesweeperSessionStore.class);
    public static final String KEY_PREFIX = "games:session:minesweeper:";
    public static final Duration SESSION_TTL = Duration.ofMinutes(30);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RedisMinesweeperSessionStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public static String redisKey(String sessionId) {
        return KEY_PREFIX + sessionId;
    }

    @Override
    public MinesweeperSession get(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return null;
        String raw = redisTemplate.opsForValue().get(redisKey(sessionId));
        if (raw == null || raw.isBlank()) return null;
        try {
            MinesweeperPersistenceSnapshot snapshot =
                    objectMapper.readValue(raw, MinesweeperPersistenceSnapshot.class);
            return MinesweeperSession.fromPersistenceSnapshot(snapshot);
        } catch (Exception e) {
            log.warn("Failed to deserialize Minesweeper session {}", sessionId, e);
            return null;
        }
    }

    @Override
    public void save(MinesweeperSession session) {
        if (session == null) return;
        try {
            String json = objectMapper.writeValueAsString(session.toPersistenceSnapshot());
            redisTemplate.opsForValue().set(redisKey(session.getSessionId()), json, SESSION_TTL);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize Minesweeper session " + session.getSessionId(), e);
        }
    }

    @Override
    public MinesweeperSession delete(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return null;
        MinesweeperSession existing = get(sessionId);
        redisTemplate.delete(redisKey(sessionId));
        return existing;
    }
}
