package com.KIRA_ZINA.backend.blackjack.service;

import com.KIRA_ZINA.backend.blackjack.domain.BlackjackSession;
import com.KIRA_ZINA.backend.blackjack.domain.BlackjackState;
import com.KIRA_ZINA.backend.blackjack.domain.DealerDifficulty;
import com.KIRA_ZINA.backend.common.exception.ResourceNotFoundException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class BlackjackSessionService {
    private static final double DEFAULT_INITIAL_BALANCE = 100.0;
    private static final Duration SESSION_TTL = Duration.ofMinutes(30);

    private final BlackjackSessionStore sessionStore;

    public BlackjackSessionService() {
        this(new InMemoryBlackjackSessionStore());
    }

    @Autowired
    public BlackjackSessionService(BlackjackSessionStore sessionStore) {
        this.sessionStore = sessionStore != null ? sessionStore : new InMemoryBlackjackSessionStore();
    }

    public BlackjackState createSession(Double initialBalance, DealerDifficulty difficulty) {
        String sessionId = UUID.randomUUID().toString();
        BlackjackSession session = new BlackjackSession(
                sessionId,
                initialBalance == null ? DEFAULT_INITIAL_BALANCE : initialBalance,
                difficulty == null ? DealerDifficulty.BASIC : difficulty
        );
        sessionStore.save(session);
        return session.state();
    }

    public BlackjackState startRound(String sessionId) {
        BlackjackSession session = requireSession(sessionId);
        BlackjackState state = session.startRound();
        sessionStore.save(session);
        return state;
    }

    public BlackjackState placeBet(String sessionId, double amount) {
        BlackjackSession session = requireSession(sessionId);
        BlackjackState state = session.placeBet(amount);
        sessionStore.save(session);
        return state;
    }

    public BlackjackState hit(String sessionId) {
        BlackjackSession session = requireSession(sessionId);
        BlackjackState state = session.hit();
        sessionStore.save(session);
        return state;
    }

    public BlackjackState stand(String sessionId) {
        BlackjackSession session = requireSession(sessionId);
        BlackjackState state = session.stand();
        sessionStore.save(session);
        return state;
    }

    public BlackjackState state(String sessionId) {
        return requireSession(sessionId).state();
    }

    public void closeSession(String sessionId) {
        BlackjackSession session = sessionStore.delete(sessionId);
        if (session != null) {
            session.close();
        }
    }

    @Scheduled(fixedDelayString = "${games.blackjack.cleanup-delay-ms:60000}")
    public void evictInactiveSessions() {
        sessionStore.evictInactive(Instant.now().minus(SESSION_TTL));
    }

    private BlackjackSession requireSession(String sessionId) {
        BlackjackSession session = sessionStore.get(sessionId);
        if (session == null) {
            throw new ResourceNotFoundException("Blackjack session not found: " + sessionId);
        }
        return session;
    }
}
