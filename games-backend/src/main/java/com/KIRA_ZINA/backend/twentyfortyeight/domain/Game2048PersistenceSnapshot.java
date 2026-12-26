package com.KIRA_ZINA.backend.twentyfortyeight.domain;

import java.time.Instant;

/**
 * Immutable persistence snapshot capturing the complete internal state of a
 * {@link Game2048Session}. Never exposed directly over HTTP.
 */
public record Game2048PersistenceSnapshot(
        String id,
        int[] cells,
        int score,
        boolean gameOver,
        boolean lastMoveChanged,
        int movesMade,
        int iceBlockCount,
        long lastIceBlockTime,
        Instant lastTouched
) {}
