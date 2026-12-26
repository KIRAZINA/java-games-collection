package com.KIRA_ZINA.backend.common.ws;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "games.storage", havingValue = "in-memory", matchIfMissing = true)
public class LocalRoomEventBus implements RoomEventBus {

    private static final Logger log = LoggerFactory.getLogger(LocalRoomEventBus.class);

    private final SimpMessagingTemplate messagingTemplate;

    public LocalRoomEventBus(@Lazy SimpMessagingTemplate messagingTemplate) {
        // Lazy proxy breaks the bean cycle:
        // GameRoomService -> RoomEventPublisher -> LocalRoomEventBus
        // -> broker config -> WebSocketConfig -> StompAuthChannelInterceptor -> GameRoomService.
        this.messagingTemplate = messagingTemplate;
    }

    @Override
    public void publish(RoomEvent event) {
        if (messagingTemplate == null || event == null || event.roomId() == null || event.roomId().isBlank()) {
            return;
        }
        try {
            messagingTemplate.convertAndSend(RoomEventPublisher.destination(event.roomId()), event);
        } catch (Exception e) {
            log.warn("Failed to publish {} event for room {}", event.type(), event.roomId(), e);
        }
    }
}
