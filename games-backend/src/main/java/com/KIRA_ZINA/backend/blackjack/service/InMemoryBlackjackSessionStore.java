package com.KIRA_ZINA.backend.blackjack.service;

import com.KIRA_ZINA.backend.blackjack.domain.BlackjackSession;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(name = "games.storage", havingValue = "in-memory", matchIfMissing = true)
public class InMemoryBlackjackSessionStore implements BlackjackSessionStore {

    private final Map<String, BlackjackSession> sessions = new ConcurrentHashMap<>();

    @Override
    public BlackjackSession get(String sessionId) {
        return sessionId != null ? sessions.get(sessionId) : null;
    }

    @Override
    public void save(BlackjackSession session) {
        if (session != null) {
            sessions.put(session.getId(), session);
        }
    }

    @Override
    public BlackjackSession delete(String sessionId) {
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
