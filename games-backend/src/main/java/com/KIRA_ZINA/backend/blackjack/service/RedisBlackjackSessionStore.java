package com.KIRA_ZINA.backend.blackjack.service;

import com.KIRA_ZINA.backend.blackjack.domain.BlackjackPersistenceSnapshot;
import com.KIRA_ZINA.backend.blackjack.domain.BlackjackSession;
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
public class RedisBlackjackSessionStore implements BlackjackSessionStore {

    private static final Logger log = LoggerFactory.getLogger(RedisBlackjackSessionStore.class);
    public static final String KEY_PREFIX = "games:session:blackjack:";
    public static final Duration SESSION_TTL = Duration.ofMinutes(30);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RedisBlackjackSessionStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public static String redisKey(String sessionId) {
        return KEY_PREFIX + sessionId;
    }

    @Override
    public BlackjackSession get(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return null;
        String raw = redisTemplate.opsForValue().get(redisKey(sessionId));
        if (raw == null || raw.isBlank()) return null;
        try {
            BlackjackPersistenceSnapshot snapshot =
                    objectMapper.readValue(raw, BlackjackPersistenceSnapshot.class);
            return BlackjackSession.fromPersistenceSnapshot(snapshot);
        } catch (Exception e) {
            log.warn("Failed to deserialize Blackjack session {}", sessionId, e);
            return null;
        }
    }

    @Override
    public void save(BlackjackSession session) {
        if (session == null) return;
        try {
            String json = objectMapper.writeValueAsString(session.toPersistenceSnapshot());
            redisTemplate.opsForValue().set(redisKey(session.getId()), json, SESSION_TTL);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize Blackjack session " + session.getId(), e);
        }
    }

    @Override
    public BlackjackSession delete(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return null;
        BlackjackSession existing = get(sessionId);
        redisTemplate.delete(redisKey(sessionId));
        return existing;
    }
}
