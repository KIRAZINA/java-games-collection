package com.KIRA_ZINA.backend.common.ws;

import java.time.Instant;

/**
 * Envelope sent on {@code /topic/rooms/{roomId}} for every room mutation.
 * Room-scoped events carry the current {@code RoomStateResponse} as payload;
 * presence events carry a {@link PresencePayload}.
 */
public record RoomEvent(
        String type,
        String roomId,
        Instant timestamp,
        Object payload
) {
    public static final String ROOM_STATE = "ROOM_STATE";
    public static final String PHASE_CHANGED = "PHASE_CHANGED";
    public static final String PLAYER_JOINED = "PLAYER_JOINED";
    public static final String PLAYER_LEFT = "PLAYER_LEFT";
    public static final String PLAYER_READY = "PLAYER_READY";
    public static final String PRESENCE = "PRESENCE";
    public static final String ERROR = "ERROR";
}
