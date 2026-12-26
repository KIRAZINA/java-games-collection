package com.KIRA_ZINA.backend.common.store;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(name = "games.storage", havingValue = "in-memory", matchIfMissing = true)
public class InMemoryPlayerTokenStore implements PlayerTokenStore {

    private final Map<String, Map<String, String>> tokensByRoom = new ConcurrentHashMap<>();

    @Override
    public String get(String roomId, String playerId) {
        Map<String, String> tokens = tokensByRoom.get(roomId);
        return tokens != null ? tokens.get(playerId) : null;
    }

    @Override
    public String putIfAbsent(String roomId, String playerId, String token) {
        return tokensByRoom.computeIfAbsent(roomId, id -> new ConcurrentHashMap<>())
                .computeIfAbsent(playerId, id -> token);
    }

    @Override
    public void put(String roomId, String playerId, String token) {
        tokensByRoom.computeIfAbsent(roomId, id -> new ConcurrentHashMap<>())
                .put(playerId, token);
    }

    @Override
    public void removePlayer(String roomId, String playerId) {
        Map<String, String> tokens = tokensByRoom.get(roomId);
        if (tokens != null) {
            tokens.remove(playerId);
        }
    }

    @Override
    public void removeRoom(String roomId) {
        tokensByRoom.remove(roomId);
    }

    @Override
    public boolean containsToken(String roomId, String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        Map<String, String> tokens = tokensByRoom.get(roomId);
        return tokens != null && tokens.values().stream().anyMatch(token::equals);
    }

    @Override
    public boolean containsTokenForPlayer(String playerId, String token) {
        if (playerId == null || token == null || token.isBlank()) {
            return false;
        }
        for (Map<String, String> tokens : tokensByRoom.values()) {
            if (token.equals(tokens.get(playerId))) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void retainRooms(Set<String> validRoomIds) {
        tokensByRoom.keySet().retainAll(validRoomIds);
    }

    public void clear() {
        tokensByRoom.clear();
    }
}
