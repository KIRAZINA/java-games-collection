package com.KIRA_ZINA.backend.common.ws;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * Facade that owns the {@link RoomEvent} envelope and destination contract,
 * delegating delivery to the active {@link RoomEventBus} (local STOMP broker
 * in {@code in-memory} mode, Redis Pub/Sub in {@code redis} mode).
 */
@Component
public class RoomEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(RoomEventPublisher.class);
    public static final String ROOM_TOPIC_PREFIX = "/topic/rooms/";

    private final RoomEventBus eventBus;
    /** Null in hand-constructed instances (unit tests); set by Spring in the app. */
    private final MeterRegistry meterRegistry;

    @Autowired
    public RoomEventPublisher(RoomEventBus eventBus, MeterRegistry meterRegistry) {
        this.eventBus = eventBus;
        this.meterRegistry = meterRegistry;
    }

    public RoomEventPublisher(RoomEventBus eventBus) {
        this(eventBus, null);
    }

    /**
     * Convenience constructor used by unit tests that supply a local
     * {@link SimpMessagingTemplate} (or {@code null} for no-op) without Spring.
     */
    public RoomEventPublisher(@Lazy SimpMessagingTemplate messagingTemplate) {
        this(messagingTemplate != null ? new LocalRoomEventBus(messagingTemplate) : null);
    }

    public static String destination(String roomId) {
        return ROOM_TOPIC_PREFIX + roomId;
    }

    public void publish(String roomId, String type, Object payload) {
        if (eventBus == null || roomId == null || roomId.isBlank()) {
            return;
        }
        try {
            RoomEvent event = new RoomEvent(type, roomId, Instant.now(), payload);
            eventBus.publish(event);
            if (meterRegistry != null) {
                Counter.builder("games.ws.events.published")
                        .description("Room events published to the STOMP/Redis event bus")
                        .tag("type", type == null ? "UNKNOWN" : type)
                        .register(meterRegistry)
                        .increment();
            }
        } catch (Exception e) {
            // A broken/slow subscriber or bus must never fail the REST mutation
            // that triggered the broadcast.
            log.warn("Failed to publish {} event for room {}", type, roomId, e);
        }
    }

    /**
     * No-op publisher used by plain unit tests that construct GameRoomService
     * without a Spring messaging context.
     */
    public static RoomEventPublisher noOp() {
        return new RoomEventPublisher((RoomEventBus) null);
    }
}
