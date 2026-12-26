package com.KIRA_ZINA.backend.common.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Publishes {@link RoomEvent} envelopes as JSON to Redis Pub/Sub so every
 * backend instance forwards them to its locally connected STOMP clients.
 */
@Component
@ConditionalOnProperty(name = "games.storage", havingValue = "redis")
public class RedisRoomEventBus implements RoomEventBus {

    private static final Logger log = LoggerFactory.getLogger(RedisRoomEventBus.class);
    public static final String ROOM_EVENTS_CHANNEL = "games:room-events";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RedisRoomEventBus(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public void publish(RoomEvent event) {
        if (event == null || event.roomId() == null || event.roomId().isBlank()) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(event);
            redisTemplate.convertAndSend(ROOM_EVENTS_CHANNEL, json);
        } catch (Exception e) {
            // Serialization or Redis errors must never fail the REST mutation
            // that triggered the room event.
            log.warn("Failed to publish {} event for room {} to Redis channel {}",
                    event.type(), event.roomId(), ROOM_EVENTS_CHANNEL, e);
        }
    }
}
