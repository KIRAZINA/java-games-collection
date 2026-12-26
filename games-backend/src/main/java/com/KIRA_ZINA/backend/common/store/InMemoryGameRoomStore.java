package com.KIRA_ZINA.backend.common.store;

import com.KIRA_ZINA.backend.common.GameRoom;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(name = "games.storage", havingValue = "in-memory", matchIfMissing = true)
public class InMemoryGameRoomStore implements GameRoomStore {

    private final Map<String, GameRoom> rooms = new ConcurrentHashMap<>();
    private final Map<String, String> playerToRoom = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> roomPlayerSessions = new ConcurrentHashMap<>();

    @Override
    public void save(GameRoom room) {
        if (room == null) return;
        rooms.put(room.getRoomId(), room);
        roomPlayerSessions.computeIfAbsent(room.getRoomId(), id -> new ConcurrentHashMap<>());
    }

    @Override
    public Optional<GameRoom> findById(String roomId) {
        return Optional.ofNullable(roomId != null ? rooms.get(roomId) : null);
    }

    @Override
    public Collection<GameRoom> findAll() {
        return rooms.values();
    }

    @Override
    public void deleteById(String roomId) {
        if (roomId == null) return;
        rooms.remove(roomId);
        roomPlayerSessions.remove(roomId);
    }

    @Override
    public boolean exists(String roomId) {
        return roomId != null && rooms.containsKey(roomId);
    }

    @Override
    public void putPlayerToRoom(String playerId, String roomId) {
        playerToRoom.put(playerId, roomId);
    }

    @Override
    public String putPlayerToRoomIfAbsent(String playerId, String roomId) {
        return playerToRoom.putIfAbsent(playerId, roomId);
    }

    @Override
    public String getRoomForPlayer(String playerId) {
        return playerId != null ? playerToRoom.get(playerId) : null;
    }

    @Override
    public void removePlayerFromRoom(String playerId) {
        if (playerId != null) {
            playerToRoom.remove(playerId);
        }
    }

    @Override
    public void removePlayerFromRoom(String playerId, String expectedRoomId) {
        if (playerId != null && expectedRoomId != null) {
            playerToRoom.remove(playerId, expectedRoomId);
        }
    }

    @Override
    public void setPlayerSession(String roomId, String playerId, String sessionId) {
        roomPlayerSessions.computeIfAbsent(roomId, id -> new ConcurrentHashMap<>())
                .put(playerId, sessionId);
    }

    @Override
    public Map<String, String> getPlayerSessions(String roomId) {
        Map<String, String> sessions = roomPlayerSessions.get(roomId);
        return sessions != null ? Collections.unmodifiableMap(sessions) : Collections.emptyMap();
    }

    @Override
    public void removePlayerSession(String roomId, String playerId) {
        Map<String, String> sessions = roomPlayerSessions.get(roomId);
        if (sessions != null) {
            sessions.remove(playerId);
        }
    }

    @Override
    public void clearRoomSessions(String roomId) {
        Map<String, String> sessions = roomPlayerSessions.get(roomId);
        if (sessions != null) {
            sessions.clear();
        } else {
            roomPlayerSessions.put(roomId, new ConcurrentHashMap<>());
        }
    }

    @Override
    public String findRoomBySessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return null;
        }
        for (Map.Entry<String, Map<String, String>> entry : roomPlayerSessions.entrySet()) {
            Map<String, String> sessions = entry.getValue();
            if (sessions != null && sessions.containsValue(sessionId)) {
                return entry.getKey();
            }
        }
        return null;
    }

    @Override
    public long countRooms() {
        return rooms.size();
    }

    @Override
    public long countPlayers() {
        return playerToRoom.size();
    }

    public void retainValidMemberships() {
        Set<String> validRoomIds = rooms.keySet();
        playerToRoom.entrySet().removeIf(entry -> !validRoomIds.contains(entry.getValue()));
        roomPlayerSessions.keySet().retainAll(validRoomIds);
    }

    public void clear() {
        rooms.clear();
        playerToRoom.clear();
        roomPlayerSessions.clear();
    }
}
