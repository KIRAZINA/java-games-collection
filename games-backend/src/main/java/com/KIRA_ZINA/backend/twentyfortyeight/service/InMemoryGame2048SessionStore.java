package com.KIRA_ZINA.backend.twentyfortyeight.service;

import com.KIRA_ZINA.backend.twentyfortyeight.domain.Game2048Session;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(name = "games.storage", havingValue = "in-memory", matchIfMissing = true)
public class InMemoryGame2048SessionStore implements Game2048SessionStore {

    private final Map<String, Game2048Session> sessions = new ConcurrentHashMap<>();

    @Override
    public Game2048Session get(String sessionId) {
        return sessionId != null ? sessions.get(sessionId) : null;
    }

    @Override
    public void save(Game2048Session session) {
        if (session != null) {
            sessions.put(session.getSessionId(), session);
        }
    }

    @Override
    public Game2048Session delete(String sessionId) {
        return sessionId != null ? sessions.remove(sessionId) : null;
    }

    @Override
    public void evictInactive(Instant expiresBefore) {
        sessions.entrySet().removeIf(entry -> entry.getValue().lastTouched().isBefore(expiresBefore));
    }

    public void clear() {
        sessions.clear();
    }
}
