package com.KIRA_ZINA.backend.common.store;

import java.util.Set;

/**
 * Storage abstraction for per-room player/spectator authentication tokens.
 * Default implementation is in-memory; Redis implementation activates when
 * {@code games.storage=redis}.
 */
public interface PlayerTokenStore {

    String get(String roomId, String playerId);

    /**
     * Stores {@code token} only if no token is currently recorded for
     * {@code (roomId, playerId)}. Returns the token stored afterwards
     * (either the existing token or the newly inserted one).
     */
    String putIfAbsent(String roomId, String playerId, String token);

    void put(String roomId, String playerId, String token);

    void removePlayer(String roomId, String playerId);

    void removeRoom(String roomId);

    boolean containsToken(String roomId, String token);

    boolean containsTokenForPlayer(String playerId, String token);

    /**
     * Optional housekeeping hook for in-memory stores. Redis relies on per-room
     * key TTLs and leaves this as a no-op.
     */
    default void retainRooms(Set<String> validRoomIds) {}
}
