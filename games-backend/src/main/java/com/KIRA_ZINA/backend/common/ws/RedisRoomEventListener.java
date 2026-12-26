package com.KIRA_ZINA.backend.common.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * Subscribes to {@link RedisRoomEventBus#ROOM_EVENTS_CHANNEL} and forwards
 * incoming {@link RoomEvent} envelopes to the local STOMP broker.
 */
@Component
@ConditionalOnProperty(name = "games.storage", havingValue = "redis")
public class RedisRoomEventListener implements MessageListener {

    private static final Logger log = LoggerFactory.getLogger(RedisRoomEventListener.class);

    private final ObjectMapper objectMapper;
    private final SimpMessagingTemplate messagingTemplate;

    public RedisRoomEventListener(ObjectMapper objectMapper,
                                  @Lazy SimpMessagingTemplate messagingTemplate) {
        this.objectMapper = objectMapper;
        this.messagingTemplate = messagingTemplate;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        if (message == null || message.getBody() == null || message.getBody().length == 0) {
            return;
        }
        String raw = new String(message.getBody(), StandardCharsets.UTF_8);
        try {
            RoomEvent event = objectMapper.readValue(raw, RoomEvent.class);
            if (event == null || event.roomId() == null || event.roomId().isBlank()) {
                log.warn("Ignoring Redis room event with missing roomId");
                return;
            }
            messagingTemplate.convertAndSend(RoomEventPublisher.destination(event.roomId()), event);
        } catch (Exception e) {
            log.warn("Failed to process Redis room event message", e);
        }
    }
}
