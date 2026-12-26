package com.KIRA_ZINA.backend.common.store;

import com.KIRA_ZINA.backend.common.GameRoom;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * Storage abstraction for {@link GameRoom} instances, player-to-room
 * memberships, and per-room game session mappings.
 */
public interface GameRoomStore {

    void save(GameRoom room);

    Optional<GameRoom> findById(String roomId);

    Collection<GameRoom> findAll();

    void deleteById(String roomId);

    boolean exists(String roomId);

    void putPlayerToRoom(String playerId, String roomId);

    /**
     * Atomically claims {@code playerId -> roomId} if not already assigned.
     * Returns {@code null} when claimed, or the existing roomId otherwise.
     */
    String putPlayerToRoomIfAbsent(String playerId, String roomId);

    String getRoomForPlayer(String playerId);

    void removePlayerFromRoom(String playerId);

    void removePlayerFromRoom(String playerId, String expectedRoomId);

    void setPlayerSession(String roomId, String playerId, String sessionId);

    Map<String, String> getPlayerSessions(String roomId);

    void removePlayerSession(String roomId, String playerId);

    void clearRoomSessions(String roomId);

    String findRoomBySessionId(String sessionId);

    long countRooms();

    long countPlayers();
}
