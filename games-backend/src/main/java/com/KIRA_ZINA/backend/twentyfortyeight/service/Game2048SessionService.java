package com.KIRA_ZINA.backend.twentyfortyeight.service;

import com.KIRA_ZINA.backend.twentyfortyeight.domain.Game2048Session;
import com.KIRA_ZINA.backend.twentyfortyeight.domain.Game2048State;
import com.KIRA_ZINA.backend.twentyfortyeight.domain.MoveDirection;
import com.KIRA_ZINA.backend.common.exception.ResourceNotFoundException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class Game2048SessionService {
    private static final Duration SESSION_TTL = Duration.ofMinutes(30);

    private final Game2048SessionStore sessionStore;

    public Game2048SessionService() {
        this(new InMemoryGame2048SessionStore());
    }

    @Autowired
    public Game2048SessionService(Game2048SessionStore sessionStore) {
        this.sessionStore = sessionStore != null ? sessionStore : new InMemoryGame2048SessionStore();
    }

    public Game2048State createSession() {
        String sessionId = UUID.randomUUID().toString();
        Game2048Session session = new Game2048Session(sessionId);
        sessionStore.save(session);
        return session.state();
    }

    public Game2048State state(String sessionId) {
        return requireSession(sessionId).state();
    }

    public Game2048State move(String sessionId, MoveDirection direction) {
        if (direction == null) {
            throw new IllegalArgumentException("Move direction is required");
        }
        Game2048Session session = requireSession(sessionId);
        Game2048State state = session.move(direction);
        sessionStore.save(session);
        return state;
    }

    public Game2048State reset(String sessionId) {
        Game2048Session session = requireSession(sessionId);
        Game2048State state = session.reset();
        sessionStore.save(session);
        return state;
    }

    public void closeSession(String sessionId) {
        Game2048Session session = sessionStore.delete(sessionId);
        if (session != null) {
            session.close();
        }
    }

    @Scheduled(fixedDelayString = "${games.2048.cleanup-delay-ms:60000}")
    public void evictInactiveSessions() {
        sessionStore.evictInactive(Instant.now().minus(SESSION_TTL));
    }

    private Game2048Session requireSession(String sessionId) {
        Game2048Session session = sessionStore.get(sessionId);
        if (session == null) {
            throw new ResourceNotFoundException("2048 session not found: " + sessionId);
        }
        return session;
    }
}
