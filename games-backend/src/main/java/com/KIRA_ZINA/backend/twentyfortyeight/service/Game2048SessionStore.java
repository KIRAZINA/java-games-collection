package com.KIRA_ZINA.backend.twentyfortyeight.service;

import com.KIRA_ZINA.backend.twentyfortyeight.domain.Game2048Session;

import java.time.Instant;

public interface Game2048SessionStore {
    Game2048Session get(String sessionId);
    void save(Game2048Session session);
    Game2048Session delete(String sessionId);
    default void evictInactive(Instant expiresBefore) {}
}
