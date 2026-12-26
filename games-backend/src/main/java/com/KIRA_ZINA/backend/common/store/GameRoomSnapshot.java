package com.KIRA_ZINA.backend.common.store;

import com.KIRA_ZINA.backend.common.GameRoom;
import com.KIRA_ZINA.backend.common.GameSettings;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Immutable persistence snapshot for {@link GameRoom}.
 * Keeps Jackson serialization concerns out of the domain class.
 */
public record GameRoomSnapshot(
        String roomId,
        String roomName,
        GameSettings settings,
        String ownerId,
        List<GameRoom.Player> players,
        List<GameRoom.Player> spectators,
        Set<String> readyPlayers,
        GameRoom.RoomPhase phase,
        long readyCheckStartTime,
        long gameStartTime,
        Instant createdAt,
        Instant lastActivity,
        String winnerId,
        int winnerScore
) {}
