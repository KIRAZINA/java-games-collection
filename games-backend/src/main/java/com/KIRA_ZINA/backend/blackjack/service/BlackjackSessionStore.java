package com.KIRA_ZINA.backend.blackjack.service;

import com.KIRA_ZINA.backend.blackjack.domain.BlackjackSession;

import java.time.Instant;

public interface BlackjackSessionStore {
    BlackjackSession get(String sessionId);
    void save(BlackjackSession session);
    BlackjackSession delete(String sessionId);
    default void evictInactive(Instant expiresBefore) {}
}
