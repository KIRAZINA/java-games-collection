package com.KIRA_ZINA.backend.blackjack.domain;

import java.time.Instant;
import java.util.List;

/**
 * Immutable persistence snapshot capturing the complete internal state of a
 * {@link BlackjackSession} (including deck cursor and hole card). Never
 * exposed over HTTP — wire reads continue to use {@link BlackjackState}.
 */
public record BlackjackPersistenceSnapshot(
        String id,
        DealerDifficulty difficulty,
        RoundPhase phase,
        RoundWinner winner,
        double balance,
        double currentBet,
        List<Card> playerCards,
        List<Card> dealerCards,
        List<Card> deckCards,
        int nextCardIndex,
        List<String> notifications,
        Instant lastTouched
) {}
