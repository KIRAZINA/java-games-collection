package com.KIRA_ZINA.backend.common.ws;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@DisplayName("RoomEventPublisher")
class RoomEventPublisherTest {

    @Test
    @DisplayName("publish sends a RoomEvent envelope to /topic/rooms/{roomId}")
    void publishesEnvelopeToRoomTopic() {
        SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
        RoomEventPublisher publisher = new RoomEventPublisher(template);
        Object payload = new Object();

        publisher.publish("room-42", RoomEvent.ROOM_STATE, payload);

        ArgumentCaptor<Object> eventCaptor = ArgumentCaptor.forClass(Object.class);
        verify(template).convertAndSend(eq("/topic/rooms/room-42"), eventCaptor.capture());
        assertThat(eventCaptor.getValue()).isInstanceOf(RoomEvent.class);
        RoomEvent event = (RoomEvent) eventCaptor.getValue();
        assertThat(event.type()).isEqualTo(RoomEvent.ROOM_STATE);
        assertThat(event.roomId()).isEqualTo("room-42");
        assertThat(event.timestamp()).isNotNull();
        assertThat(event.payload()).isSameAs(payload);
    }

    @Test
    @DisplayName("noOp publisher ignores broadcasts")
    void noOpPublisherIsSafe() {
        RoomEventPublisher.noOp().publish("room-1", RoomEvent.ROOM_STATE, "payload");
    }
}
