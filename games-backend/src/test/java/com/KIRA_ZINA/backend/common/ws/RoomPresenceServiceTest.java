package com.KIRA_ZINA.backend.common.ws;

import com.KIRA_ZINA.backend.common.GameRoom;
import com.KIRA_ZINA.backend.common.GameRoomService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.KIRA_ZINA.backend.config.StompAuthChannelInterceptor;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("RoomPresenceService")
class RoomPresenceServiceTest {

    private static final String ROOM = "room-1";
    private static final String PLAYER = "player-1";
    private static final long GRACE_MS = 20_000L;

    private GameRoomService roomService;
    private RoomEventPublisher publisher;
    private TaskScheduler taskScheduler;
    private ScheduledFuture<?> scheduledFuture;
    private RoomPresenceService presenceService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        roomService = mock(GameRoomService.class);
        publisher = mock(RoomEventPublisher.class);
        taskScheduler = mock(TaskScheduler.class);
        scheduledFuture = mock(ScheduledFuture.class);
        when(taskScheduler.schedule(any(Runnable.class), any(Instant.class)))
                .thenAnswer(invocation -> scheduledFuture);
        presenceService = new RoomPresenceService(roomService, publisher, taskScheduler, GRACE_MS);
    }

    @Test
    @DisplayName("connect records the session and broadcasts PRESENCE connected=true")
    void connectPublishesPresence() {
        presenceService.handleSessionConnected("sess-1", ROOM, PLAYER);

        assertThat(presenceService.activeSessionCount()).isEqualTo(1);
        PresencePayload payload = publishedPresence();
        assertThat(payload.playerId()).isEqualTo(PLAYER);
        assertThat(payload.connected()).isTrue();
        assertThat(payload.graceSeconds()).isNull();
    }

    @Test
    @DisplayName("last disconnect broadcasts connected=false with graceSeconds=20 and schedules expiry")
    void disconnectSchedulesGraceAndPublishesOffline() {
        presenceService.handleSessionConnected("sess-1", ROOM, PLAYER);
        clearInvocations(publisher);
        Instant before = Instant.now();

        presenceService.handleSessionDisconnected("sess-1");

        assertThat(presenceService.activeSessionCount()).isZero();
        PresencePayload payload = publishedPresence();
        assertThat(payload.connected()).isFalse();
        assertThat(payload.graceSeconds()).isEqualTo(20);
        ArgumentCaptor<Instant> scheduledAt = ArgumentCaptor.forClass(Instant.class);
        verify(taskScheduler).schedule(any(Runnable.class), scheduledAt.capture());
        assertThat(scheduledAt.getValue()).isAfterOrEqualTo(before.plusMillis(GRACE_MS));
        assertThat(presenceService.hasPendingGraceTask(ROOM, PLAYER)).isTrue();
    }

    @Test
    @DisplayName("disconnect with another active session for the same player stays online")
    void disconnectWithOtherSessionStaysOnline() {
        presenceService.handleSessionConnected("sess-1", ROOM, PLAYER);
        presenceService.handleSessionConnected("sess-2", ROOM, PLAYER);
        clearInvocations(publisher, taskScheduler);

        presenceService.handleSessionDisconnected("sess-1");

        assertThat(presenceService.activeSessionCount()).isEqualTo(1);
        verify(publisher, never()).publish(anyString(), anyString(), any());
        verify(taskScheduler, never()).schedule(any(Runnable.class), any(Instant.class));
        assertThat(presenceService.hasPendingGraceTask(ROOM, PLAYER)).isFalse();
    }

    @Test
    @DisplayName("reconnect cancels the pending grace task and a stale expiry runnable does nothing")
    void reconnectCancelsPendingGrace() {
        presenceService.handleSessionConnected("sess-1", ROOM, PLAYER);
        presenceService.handleSessionDisconnected("sess-1");
        ArgumentCaptor<Runnable> expiryTask = ArgumentCaptor.forClass(Runnable.class);
        verify(taskScheduler).schedule(expiryTask.capture(), any(Instant.class));
        assertThat(presenceService.hasPendingGraceTask(ROOM, PLAYER)).isTrue();

        presenceService.handleSessionConnected("sess-2", ROOM, PLAYER);

        verify(scheduledFuture).cancel(false);
        assertThat(presenceService.hasPendingGraceTask(ROOM, PLAYER)).isFalse();
        assertThat(presenceService.activeSessionCount()).isEqualTo(1);

        expiryTask.getValue().run();
        verify(roomService, never()).leaveRoom(anyString());
    }

    @Test
    @DisplayName("grace expiry leaves the player when the room still exists")
    void graceExpiryLeavesPlayer() {
        when(roomService.getRoom(ROOM)).thenReturn(Optional.of(mock(GameRoom.class)));
        when(roomService.getRoomForPlayer(PLAYER)).thenReturn(ROOM);
        presenceService.handleSessionConnected("sess-1", ROOM, PLAYER);
        presenceService.handleSessionDisconnected("sess-1");
        Runnable expiryTask = capturedExpiryTask();
        clearInvocations(roomService, publisher);

        expiryTask.run();

        verify(roomService).leaveRoom(PLAYER);
        assertThat(presenceService.hasPendingGraceTask(ROOM, PLAYER)).isFalse();
        PresencePayload payload = publishedPresence();
        assertThat(payload.connected()).isFalse();
        assertThat(payload.graceSeconds()).isZero();
    }

    @Test
    @DisplayName("grace expiry handles an already-deleted room without crashing or calling leaveRoom")
    void graceExpiryHandlesDeletedRoom() {
        when(roomService.getRoom(ROOM)).thenReturn(Optional.empty());
        presenceService.handleSessionConnected("sess-1", ROOM, PLAYER);
        presenceService.handleSessionDisconnected("sess-1");
        Runnable expiryTask = capturedExpiryTask();
        clearInvocations(roomService, publisher);

        expiryTask.run();

        verify(roomService, never()).leaveRoom(anyString());
        assertThat(presenceService.hasPendingGraceTask(ROOM, PLAYER)).isFalse();
    }

    @Test
    @DisplayName("grace expiry handles a player who already left via REST")
    void graceExpiryHandlesPlayerAlreadyLeft() {
        when(roomService.getRoom(ROOM)).thenReturn(Optional.of(mock(GameRoom.class)));
        when(roomService.getRoomForPlayer(PLAYER)).thenReturn(null);
        presenceService.handleSessionConnected("sess-1", ROOM, PLAYER);
        presenceService.handleSessionDisconnected("sess-1");
        Runnable expiryTask = capturedExpiryTask();
        clearInvocations(roomService, publisher);

        expiryTask.run();

        verify(roomService, never()).leaveRoom(anyString());
        assertThat(presenceService.hasPendingGraceTask(ROOM, PLAYER)).isFalse();
    }

    @Test
    @DisplayName("Spring SessionConnectedEvent/SessionDisconnectEvent listeners track authenticated sessions")
    void eventListenersTrackPresence() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setSessionId("sess-event");
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(StompAuthChannelInterceptor.ATTR_ROOM_ID, ROOM);
        attributes.put(StompAuthChannelInterceptor.ATTR_PLAYER_ID, PLAYER);
        accessor.setSessionAttributes(attributes);
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        presenceService.onSessionConnected(new SessionConnectedEvent(this, message));
        assertThat(presenceService.activeSessionCount()).isEqualTo(1);
        assertThat(publishedPresence().connected()).isTrue();

        clearInvocations(publisher);
        presenceService.onSessionDisconnected(
                new SessionDisconnectEvent(this, message, "sess-event", CloseStatus.NORMAL));
        assertThat(presenceService.activeSessionCount()).isZero();
        PresencePayload offline = publishedPresence();
        assertThat(offline.connected()).isFalse();
        assertThat(offline.graceSeconds()).isEqualTo(20);
    }

    private PresencePayload publishedPresence() {
        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publish(eq(ROOM), eq(RoomEvent.PRESENCE), payloadCaptor.capture());
        assertThat(payloadCaptor.getValue()).isInstanceOf(PresencePayload.class);
        return (PresencePayload) payloadCaptor.getValue();
    }

    private Runnable capturedExpiryTask() {
        ArgumentCaptor<Runnable> taskCaptor = ArgumentCaptor.forClass(Runnable.class);
        verify(taskScheduler).schedule(taskCaptor.capture(), any(Instant.class));
        return taskCaptor.getValue();
    }
}
