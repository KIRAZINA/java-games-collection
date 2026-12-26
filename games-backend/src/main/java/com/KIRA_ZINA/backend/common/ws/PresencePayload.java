package com.KIRA_ZINA.backend.common.ws;

/**
 * Payload for {@link RoomEvent#PRESENCE} events.
 *
 * @param playerId     player whose WebSocket presence changed
 * @param connected    true when at least one WebSocket session is active
 * @param graceSeconds disconnect grace window in seconds; null on connect and 0 once expired
 */
public record PresencePayload(
        String playerId,
        boolean connected,
        Integer graceSeconds
) {
}
