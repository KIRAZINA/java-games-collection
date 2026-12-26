package com.KIRA_ZINA.backend.minesweeper.service;

import com.KIRA_ZINA.backend.minesweeper.domain.MinesweeperSession;
import com.KIRA_ZINA.backend.minesweeper.domain.MinesweeperState;
import com.KIRA_ZINA.backend.common.exception.ResourceNotFoundException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class MinesweeperSessionService {
    private static final Duration SESSION_TTL = Duration.ofMinutes(30);

    private final MinesweeperSessionStore sessionStore;

    public MinesweeperSessionService() {
        this(new InMemoryMinesweeperSessionStore());
    }

    @Autowired
    public MinesweeperSessionService(MinesweeperSessionStore sessionStore) {
        this.sessionStore = sessionStore != null ? sessionStore : new InMemoryMinesweeperSessionStore();
    }

    public MinesweeperState createSession(Integer rows, Integer cols, Integer mines) {
        String sessionId = UUID.randomUUID().toString();
        MinesweeperSession session = new MinesweeperSession(
                sessionId,
                rows == null ? 9 : rows,
                cols == null ? 9 : cols,
                mines == null ? 10 : mines
        );
        sessionStore.save(session);
        return session.state();
    }

    public MinesweeperState state(String sessionId) {
        return requireSession(sessionId).state();
    }

    public MinesweeperState open(String sessionId, int row, int col) {
        MinesweeperSession session = requireSession(sessionId);
        MinesweeperState state = session.open(row, col);
        sessionStore.save(session);
        return state;
    }

    public MinesweeperState toggleFlag(String sessionId, int row, int col) {
        MinesweeperSession session = requireSession(sessionId);
        MinesweeperState state = session.toggleFlag(row, col);
        sessionStore.save(session);
        return state;
    }

    public MinesweeperState reset(String sessionId) {
        MinesweeperSession session = requireSession(sessionId);
        MinesweeperState state = session.reset();
        sessionStore.save(session);
        return state;
    }

    public MinesweeperState nextBoard(String sessionId) {
        MinesweeperSession session = requireSession(sessionId);
        MinesweeperState state = session.nextBoard();
        sessionStore.save(session);
        return state;
    }

    public void closeSession(String sessionId) {
        MinesweeperSession session = sessionStore.delete(sessionId);
        if (session != null) {
            session.close();
        }
    }

    @Scheduled(fixedDelayString = "${games.minesweeper.cleanup-delay-ms:60000}")
    public void evictInactiveSessions() {
        sessionStore.evictInactive(Instant.now().minus(SESSION_TTL));
    }

    private MinesweeperSession requireSession(String sessionId) {
        MinesweeperSession session = sessionStore.get(sessionId);
        if (session == null) {
            throw new ResourceNotFoundException("Minesweeper session not found: " + sessionId);
        }
        return session;
    }
}
