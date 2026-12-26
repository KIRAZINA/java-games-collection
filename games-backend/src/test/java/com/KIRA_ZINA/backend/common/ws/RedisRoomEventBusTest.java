package com.KIRA_ZINA.backend.common.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.connection.DefaultMessage;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@DisplayName("Redis Pub/Sub RoomEvent fan-out")
class RedisRoomEventBusTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Test
    @DisplayName("RedisRoomEventBus serializes RoomEvent JSON and publishes to games:room-events")
    void busPublishesSerializedEvent() throws Exception {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        RedisRoomEventBus bus = new RedisRoomEventBus(redisTemplate, objectMapper);
        RoomEvent event = new RoomEvent(
                RoomEvent.PHASE_CHANGED, "room-99", Instant.parse("2026-12-26T12:00:00Z"),
                Map.of("roomPhase", "GAME_OVER"));

        bus.publish(event);

        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(redisTemplate).convertAndSend(eq(RedisRoomEventBus.ROOM_EVENTS_CHANNEL), jsonCaptor.capture());
        RoomEvent decoded = objectMapper.readValue(jsonCaptor.getValue(), RoomEvent.class);
        assertThat(decoded.type()).isEqualTo(RoomEvent.PHASE_CHANGED);
        assertThat(decoded.roomId()).isEqualTo("room-99");
        assertThat(decoded.timestamp()).isEqualTo(Instant.parse("2026-12-26T12:00:00Z"));
        assertThat(decoded.payload()).isEqualTo(Map.of("roomPhase", "GAME_OVER"));
    }

    @Test
    @DisplayName("RedisRoomEventBus swallows Redis failures so mutations never fail")
    void busIsolatesRedisErrors() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        doThrow(new RuntimeException("redis down"))
                .when(redisTemplate).convertAndSend(anyString(), anyString());
        RedisRoomEventBus bus = new RedisRoomEventBus(redisTemplate, objectMapper);

        bus.publish(new RoomEvent(RoomEvent.ROOM_STATE, "room-1", Instant.now(), Map.of()));
    }

    @Test
    @DisplayName("RedisRoomEventListener deserializes RoomEvent and forwards to /topic/rooms/{roomId}")
    void listenerForwardsEventToLocalBroker() throws Exception {
        SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
        RedisRoomEventListener listener = new RedisRoomEventListener(objectMapper, template);
        RoomEvent original = new RoomEvent(
                RoomEvent.ROOM_STATE, "room-42", Instant.parse("2026-12-26T12:05:00Z"),
                Map.of("roomId", "room-42", "roomPhase", "LOBBY"));
        byte[] body = objectMapper.writeValueAsString(original).getBytes(StandardCharsets.UTF_8);
        Message message = new DefaultMessage(
                RedisRoomEventBus.ROOM_EVENTS_CHANNEL.getBytes(StandardCharsets.UTF_8), body);

        listener.onMessage(message, null);

        ArgumentCaptor<RoomEvent> captor = ArgumentCaptor.forClass(RoomEvent.class);
        verify(template).convertAndSend(eq("/topic/rooms/room-42"), captor.capture());
        assertThat(captor.getValue().type()).isEqualTo(RoomEvent.ROOM_STATE);
        assertThat(captor.getValue().roomId()).isEqualTo("room-42");
        assertThat(captor.getValue().timestamp()).isEqualTo(original.timestamp());
        assertThat(captor.getValue().payload()).isEqualTo(original.payload());
    }

    @Test
    @DisplayName("RedisRoomEventListener ignores malformed JSON and missing roomId")
    void listenerIgnoresInvalidMessages() throws Exception {
        SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
        RedisRoomEventListener listener = new RedisRoomEventListener(objectMapper, template);
        byte[] channel = RedisRoomEventBus.ROOM_EVENTS_CHANNEL.getBytes(StandardCharsets.UTF_8);

        listener.onMessage(new DefaultMessage(channel, "{bad-json".getBytes(StandardCharsets.UTF_8)), null);
        listener.onMessage(new DefaultMessage(channel,
                objectMapper.writeValueAsString(new RoomEvent(RoomEvent.ROOM_STATE, "", Instant.now(), null))
                        .getBytes(StandardCharsets.UTF_8)), null);

        verifyNoInteractions(template);
    }
}
