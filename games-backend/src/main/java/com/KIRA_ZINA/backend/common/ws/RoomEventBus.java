package com.KIRA_ZINA.backend.common.ws;

/**
 * Delivery transport for {@link RoomEvent} envelopes.
 *
 * <p>In {@code in-memory} mode events go straight to the local STOMP broker;
 * in {@code redis} mode events are published over Redis Pub/Sub so every
 * backend instance fans them out to its locally connected WebSocket clients.
 */
public interface RoomEventBus {
    void publish(RoomEvent event);
}
