package com.KIRA_ZINA.backend.twentyfortyeight.service;

import com.KIRA_ZINA.backend.twentyfortyeight.domain.Game2048PersistenceSnapshot;
import com.KIRA_ZINA.backend.twentyfortyeight.domain.Game2048Session;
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
public class RedisGame2048SessionStore implements Game2048SessionStore {

    private static final Logger log = LoggerFactory.getLogger(RedisGame2048SessionStore.class);
    public static final String KEY_PREFIX = "games:session:2048:";
    public static final Duration SESSION_TTL = Duration.ofMinutes(30);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RedisGame2048SessionStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public static String redisKey(String sessionId) {
        return KEY_PREFIX + sessionId;
    }

    @Override
    public Game2048Session get(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return null;
        String raw = redisTemplate.opsForValue().get(redisKey(sessionId));
        if (raw == null || raw.isBlank()) return null;
        try {
            Game2048PersistenceSnapshot snapshot =
                    objectMapper.readValue(raw, Game2048PersistenceSnapshot.class);
            return Game2048Session.fromPersistenceSnapshot(snapshot);
        } catch (Exception e) {
            log.warn("Failed to deserialize 2048 session {}", sessionId, e);
            return null;
        }
    }

    @Override
    public void save(Game2048Session session) {
        if (session == null) return;
        try {
            String json = objectMapper.writeValueAsString(session.toPersistenceSnapshot());
            redisTemplate.opsForValue().set(redisKey(session.getSessionId()), json, SESSION_TTL);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize 2048 session " + session.getSessionId(), e);
        }
    }

    @Override
    public Game2048Session delete(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return null;
        Game2048Session existing = get(sessionId);
        redisTemplate.delete(redisKey(sessionId));
        return existing;
    }
}
