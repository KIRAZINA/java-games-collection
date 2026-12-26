package com.KIRA_ZINA.backend.minesweeper.service;

import com.KIRA_ZINA.backend.minesweeper.domain.MinesweeperSession;

import java.time.Instant;

public interface MinesweeperSessionStore {
    MinesweeperSession get(String sessionId);
    void save(MinesweeperSession session);
    MinesweeperSession delete(String sessionId);
    default void evictInactive(Instant expiresBefore) {}
}
