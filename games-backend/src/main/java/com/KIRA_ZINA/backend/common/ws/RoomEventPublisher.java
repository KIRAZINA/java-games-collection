package com.KIRA_ZINA.backend.common.ws;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * Thin wrapper around {@link SimpMessagingTemplate} that owns the broadcast
 * destination contract for room events. Keeping it behind one small method
 * lets GameRoomService stay unit-testable without a broker.
 */
@Component
public class RoomEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(RoomEventPublisher.class);
    public static final String ROOM_TOPIC_PREFIX = "/topic/rooms/";

    private final SimpMessagingTemplate messagingTemplate;

    public RoomEventPublisher(@Lazy SimpMessagingTemplate messagingTemplate) {
        // Lazy proxy breaks the bean cycle:
        // GameRoomService -> RoomEventPublisher -> broker config -> WebSocketConfig
        // -> StompAuthChannelInterceptor -> GameRoomService.
        this.messagingTemplate = messagingTemplate;
    }

    public static String destination(String roomId) {
        return ROOM_TOPIC_PREFIX + roomId;
    }

    public void publish(String roomId, String type, Object payload) {
        if (messagingTemplate == null || roomId == null || roomId.isBlank()) {
            return;
        }
        try {
            RoomEvent event = new RoomEvent(type, roomId, Instant.now(), payload);
            messagingTemplate.convertAndSend(destination(roomId), event);
        } catch (Exception e) {
            // A broken/slow subscriber must never fail the REST mutation that
            // triggered the broadcast.
            log.warn("Failed to publish {} event for room {}", type, roomId, e);
        }
    }

    /**
     * No-op publisher used by plain unit tests that construct GameRoomService
     * without a Spring messaging context.
     */
    public static RoomEventPublisher noOp() {
        return new RoomEventPublisher(null);
    }
}
