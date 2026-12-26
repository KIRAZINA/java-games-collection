package com.KIRA_ZINA.backend.minesweeper.domain;

import java.time.Instant;
import java.util.List;

/**
 * Immutable persistence snapshot capturing the complete internal state of a
 * {@link MinesweeperSession}. Never exposed directly over HTTP.
 */
public record MinesweeperPersistenceSnapshot(
        String id,
        int rows,
        int cols,
        int totalMines,
        int[] mineIndices,
        List<MinesweeperCellState> states,
        boolean gameOver,
        boolean won,
        boolean firstClickDone,
        int flagsPlaced,
        int openedCells,
        int boardsCleared,
        boolean isLocked,
        Instant lastTouched
) {}
