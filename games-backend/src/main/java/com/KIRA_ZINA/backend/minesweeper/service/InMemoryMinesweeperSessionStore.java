package com.KIRA_ZINA.backend.minesweeper.service;

import com.KIRA_ZINA.backend.minesweeper.domain.MinesweeperSession;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(name = "games.storage", havingValue = "in-memory", matchIfMissing = true)
public class InMemoryMinesweeperSessionStore implements MinesweeperSessionStore {

    private final Map<String, MinesweeperSession> sessions = new ConcurrentHashMap<>();

    @Override
    public MinesweeperSession get(String sessionId) {
        return sessionId != null ? sessions.get(sessionId) : null;
    }

    @Override
    public void save(MinesweeperSession session) {
        if (session != null) {
            sessions.put(session.getSessionId(), session);
        }
    }

    @Override
    public MinesweeperSession delete(String sessionId) {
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
