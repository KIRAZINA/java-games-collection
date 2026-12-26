package com.KIRA_ZINA.backend.common.ws;

import com.KIRA_ZINA.backend.blackjack.service.BlackjackSessionService;
import com.KIRA_ZINA.backend.common.GameRoom;
import com.KIRA_ZINA.backend.common.GameRoomService;
import com.KIRA_ZINA.backend.common.GameSettings;
import com.KIRA_ZINA.backend.common.GameType;
import com.KIRA_ZINA.backend.common.RoomStateResponse;
import com.KIRA_ZINA.backend.minesweeper.domain.MinesweeperState;
import com.KIRA_ZINA.backend.minesweeper.service.MinesweeperSessionService;
import com.KIRA_ZINA.backend.twentyfortyeight.service.Game2048SessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("GameRoomService event broadcasts")
class GameRoomEventBroadcastTest {

    private GameRoomService roomService;
    private RoomEventPublisher publisher;
    private MinesweeperSessionService minesweeperService;

    @BeforeEach
    void setUp() {
        BlackjackSessionService bj = mock(BlackjackSessionService.class);
        minesweeperService = mock(MinesweeperSessionService.class);
        Game2048SessionService tf = mock(Game2048SessionService.class);
        when(bj.state(any())).thenThrow(new IllegalArgumentException("not found"));
        when(minesweeperService.state(any())).thenThrow(new IllegalArgumentException("not found"));
        when(tf.state(any())).thenThrow(new IllegalArgumentException("not found"));
        publisher = mock(RoomEventPublisher.class);
        roomService = new GameRoomService(bj, minesweeperService, tf, publisher);
    }

    @Test
    @DisplayName("joinRoom and leaveRoom broadcast PLAYER_JOINED / PLAYER_LEFT with RoomStateResponse")
    void joinAndLeaveBroadcastRoomState() {
        GameRoom.RoomSummary created = roomService.createRoom(
                "Broadcast Join", GameSettings.defaultFor(GameType.BLACKJACK), "owner-j", "Owner");

        roomService.joinRoom(created.roomId(), "player-j", "Joiner", null);

        ArgumentCaptor<Object> joinedPayload = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publish(eq(created.roomId()), eq(RoomEvent.PLAYER_JOINED), joinedPayload.capture());
        assertThat(joinedPayload.getValue()).isInstanceOf(RoomStateResponse.class);
        assertThat(((RoomStateResponse) joinedPayload.getValue()).playerCount()).isEqualTo(2);

        clearInvocations(publisher);
        roomService.leaveRoom("player-j");

        ArgumentCaptor<Object> leftPayload = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publish(eq(created.roomId()), eq(RoomEvent.PLAYER_LEFT), leftPayload.capture());
        assertThat(leftPayload.getValue()).isInstanceOf(RoomStateResponse.class);
        assertThat(((RoomStateResponse) leftPayload.getValue()).playerCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("spectator join/leave and session registration broadcast ROOM_STATE")
    void spectatorAndSessionRegistrationBroadcastRoomState() {
        GameRoom.RoomSummary created = roomService.createRoom(
                "Broadcast Spectate", GameSettings.defaultFor(GameType.BLACKJACK), "owner-s", "Owner");

        roomService.joinAsSpectator(created.roomId(), "spectator-s", "Watcher");
        verify(publisher).publish(eq(created.roomId()), eq(RoomEvent.ROOM_STATE), any(RoomStateResponse.class));

        clearInvocations(publisher);
        assertThat(roomService.leaveAsSpectator(created.roomId(), "spectator-s")).isTrue();
        verify(publisher).publish(eq(created.roomId()), eq(RoomEvent.ROOM_STATE), any(RoomStateResponse.class));

        clearInvocations(publisher);
        roomService.registerPlayerSession(created.roomId(), "owner-s", "session-s");
        verify(publisher).publish(eq(created.roomId()), eq(RoomEvent.ROOM_STATE), any(RoomStateResponse.class));
    }

    @Test
    @DisplayName("markPlayerReady broadcasts PLAYER_READY with the updated phase, including game start")
    void markReadyBroadcastsUpdatedPhase() {
        GameRoom.RoomSummary created = roomService.createRoom(
                "Broadcast Ready", GameSettings.defaultFor(GameType.BLACKJACK), "owner-r", "Owner");
        roomService.joinRoom(created.roomId(), "player-r", "Second", null);
        clearInvocations(publisher);

        roomService.markPlayerReady(created.roomId(), "owner-r");
        ArgumentCaptor<Object> firstPayload = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publish(eq(created.roomId()), eq(RoomEvent.PLAYER_READY), firstPayload.capture());
        RoomStateResponse firstState = (RoomStateResponse) firstPayload.getValue();
        assertThat(firstState.readyCount()).isEqualTo(1);
        assertThat(firstState.roomPhase()).isEqualTo("LOBBY");

        clearInvocations(publisher);
        roomService.markPlayerReady(created.roomId(), "player-r");
        ArgumentCaptor<Object> secondPayload = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publish(eq(created.roomId()), eq(RoomEvent.PLAYER_READY), secondPayload.capture());
        RoomStateResponse secondState = (RoomStateResponse) secondPayload.getValue();
        assertThat(secondState.allPlayersReady()).isTrue();
        assertThat(secondState.roomPhase()).isEqualTo("PLAYING");
    }

    @Test
    @DisplayName("tickRoomPhases broadcasts PHASE_CHANGED for READY_CHECK -> PLAYING and PLAYING -> GAME_OVER")
    void tickBroadcastsPhaseChanges() throws Exception {
        GameSettings settings = new GameSettings(
                GameType.MINESWEEPER,
                Map.of("rows", 4, "cols", 4, "mines", 2),
                false, null, false, 2, 5, false);
        GameRoom.RoomSummary created = roomService.createRoom("Broadcast Tick", settings, "owner-t", "Owner");
        roomService.joinRoom(created.roomId(), "player-t", "Second", null);
        roomService.markPlayerReady(created.roomId(), "owner-t");
        roomService.markPlayerReady(created.roomId(), "player-t");
        GameRoom room = roomService.getRoom(created.roomId()).orElseThrow();
        assertThat(room.getPhase()).isEqualTo(GameRoom.RoomPhase.READY_CHECK);

        setLongField(room, "readyCheckStartTime", System.currentTimeMillis() - 10_000);
        clearInvocations(publisher);
        roomService.tickRoomPhases();

        ArgumentCaptor<Object> readyPayload = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publish(eq(created.roomId()), eq(RoomEvent.PHASE_CHANGED), readyPayload.capture());
        assertThat(((RoomStateResponse) readyPayload.getValue()).roomPhase()).isEqualTo("PLAYING");

        setLongField(room, "gameStartTime", System.currentTimeMillis() - 60_000);
        clearInvocations(publisher);
        roomService.tickRoomPhases();

        ArgumentCaptor<Object> settledPayload = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publish(eq(created.roomId()), eq(RoomEvent.PHASE_CHANGED), settledPayload.capture());
        assertThat(((RoomStateResponse) settledPayload.getValue()).roomPhase()).isEqualTo("GAME_OVER");
    }

    @Test
    @DisplayName("broadcastSessionState publishes ROOM_STATE for a session registered to a room")
    void broadcastSessionStateFindsRoomBySession() {
        doReturn(new MinesweeperState(
                "session-action", 9, 9, 10, 0, 10, true, false, false, 0,
                List.of(), 0, false)).when(minesweeperService).state("session-action");
        GameRoom.RoomSummary created = roomService.createRoom(
                "Broadcast Action", GameSettings.defaultFor(GameType.MINESWEEPER), "owner-a", "Owner");
        roomService.registerPlayerSession(created.roomId(), "owner-a", "session-action");
        clearInvocations(publisher);

        roomService.broadcastSessionState("session-action");

        verify(publisher).publish(eq(created.roomId()), eq(RoomEvent.ROOM_STATE), any(RoomStateResponse.class));
    }

    @Test
    @DisplayName("broadcastSessionState ignores sessions that are not linked to a room")
    void broadcastSessionStateIgnoresUnknownSession() {
        roomService.broadcastSessionState("unknown-session");
        org.mockito.Mockito.verifyNoInteractions(publisher);
    }

    private static void setLongField(GameRoom room, String name, long value) throws Exception {
        Field field = GameRoom.class.getDeclaredField(name);
        field.setAccessible(true);
        field.setLong(room, value);
    }
}
