package com.KIRA_ZINA.backend.common.ws;

import com.KIRA_ZINA.backend.blackjack.domain.BlackjackState;
import com.KIRA_ZINA.backend.blackjack.domain.DealerDifficulty;
import com.KIRA_ZINA.backend.blackjack.domain.RoundPhase;
import com.KIRA_ZINA.backend.blackjack.domain.RoundWinner;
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
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("GameRoomService event broadcasts")
class GameRoomEventBroadcastTest {

    private GameRoomService roomService;
    private RoomEventPublisher publisher;
    private BlackjackSessionService blackjackService;
    private MinesweeperSessionService minesweeperService;

    @BeforeEach
    void setUp() {
        blackjackService = mock(BlackjackSessionService.class);
        minesweeperService = mock(MinesweeperSessionService.class);
        Game2048SessionService tf = mock(Game2048SessionService.class);
        when(blackjackService.state(any())).thenThrow(new IllegalArgumentException("not found"));
        when(minesweeperService.state(any())).thenThrow(new IllegalArgumentException("not found"));
        when(tf.state(any())).thenThrow(new IllegalArgumentException("not found"));
        publisher = mock(RoomEventPublisher.class);
        roomService = new GameRoomService(blackjackService, minesweeperService, tf, publisher);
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

    @Test
    @DisplayName("Blackjack timer expiry settles multiplayer room on balance and broadcasts PHASE_CHANGED")
    void blackjackTimerSettlementUsesBalanceAndBroadcasts() throws Exception {
        GameRoom.RoomSummary created = roomService.createRoom(
                "BJ Settle", mpBlackjack(60), "bj-a", "A");
        String roomId = created.roomId();
        roomService.joinRoom(roomId, "bj-b", "B", null);
        doReturn(bjState("bj-session-a", 90.0)).when(blackjackService).state("bj-session-a");
        doReturn(bjState("bj-session-b", 150.0)).when(blackjackService).state("bj-session-b");
        roomService.registerPlayerSession(roomId, "bj-a", "bj-session-a");
        roomService.registerPlayerSession(roomId, "bj-b", "bj-session-b");
        roomService.markPlayerReady(roomId, "bj-a");
        roomService.markPlayerReady(roomId, "bj-b");
        GameRoom room = roomService.getRoom(roomId).orElseThrow();
        assertThat(room.getPhase()).isEqualTo(GameRoom.RoomPhase.PLAYING);
        setLongField(room, "gameStartTime", System.currentTimeMillis() - 120_000);
        clearInvocations(publisher);

        roomService.tickRoomPhases();

        assertThat(room.getPhase()).isEqualTo(GameRoom.RoomPhase.GAME_OVER);
        assertThat(room.getWinnerId()).isEqualTo("bj-b");
        assertThat(room.getWinnerScore()).isEqualTo(150);
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publish(eq(roomId), eq(RoomEvent.PHASE_CHANGED), payload.capture());
        RoomStateResponse state = (RoomStateResponse) payload.getValue();
        assertThat(state.roomPhase()).isEqualTo("GAME_OVER");
        assertThat(state.winnerId()).isEqualTo("bj-b");
        assertThat(state.winnerScore()).isEqualTo(150);
    }

    @Test
    @DisplayName("Blackjack settlement tie-break picks the lexicographically smaller playerId deterministically")
    void blackjackSettlementTieBreakIsDeterministic() throws Exception {
        GameRoom.RoomSummary created = roomService.createRoom(
                "BJ Tie", mpBlackjack(60), "bj-z", "Z");
        String roomId = created.roomId();
        roomService.joinRoom(roomId, "bj-a", "A", null);
        doReturn(bjState("bj-session-z", 100.0)).when(blackjackService).state("bj-session-z");
        doReturn(bjState("bj-session-a", 100.0)).when(blackjackService).state("bj-session-a");
        roomService.registerPlayerSession(roomId, "bj-z", "bj-session-z");
        roomService.registerPlayerSession(roomId, "bj-a", "bj-session-a");
        roomService.markPlayerReady(roomId, "bj-z");
        roomService.markPlayerReady(roomId, "bj-a");
        GameRoom room = roomService.getRoom(roomId).orElseThrow();
        setLongField(room, "gameStartTime", System.currentTimeMillis() - 120_000);

        roomService.tickRoomPhases();

        assertThat(room.getPhase()).isEqualTo(GameRoom.RoomPhase.GAME_OVER);
        assertThat(room.getWinnerId()).isEqualTo("bj-a");
        assertThat(room.getWinnerScore()).isEqualTo(100);
    }

    @Test
    @DisplayName("Solo Blackjack stays untimed (time limit clamped to 0) and never settles on the timer")
    void soloBlackjackRemainsUntimed() throws Exception {
        doReturn(bjState("solo-session", 100.0)).when(blackjackService).createSession(any(), any());
        GameSettings solo = new GameSettings(
                GameType.BLACKJACK,
                Map.of("initialBalance", 100.0, "difficulty", "BASIC"),
                false, null, false, 1, 30, true);
        GameRoom.RoomSummary created = roomService.createRoom("Solo BJ", solo, "solo-bj", "Solo");
        GameRoom room = roomService.getRoom(created.roomId()).orElseThrow();
        assertThat(room.getSettings().timeLimitSeconds()).isZero();
        assertThat(room.getPhase()).isEqualTo(GameRoom.RoomPhase.PLAYING);
        setLongField(room, "gameStartTime", System.currentTimeMillis() - 120_000);
        clearInvocations(publisher);

        roomService.tickRoomPhases();

        assertThat(room.getPhase()).isEqualTo(GameRoom.RoomPhase.PLAYING);
        verifyNoInteractions(publisher);
    }

    @Test
    @DisplayName("rematch resets settled room to LOBBY, clears sessions/readiness/winner, broadcasts PHASE_CHANGED")
    void rematchResetsAndBroadcasts() throws Exception {
        GameRoom.RoomSummary created = roomService.createRoom(
                "BJ Rematch", mpBlackjack(60), "bj-a", "A");
        String roomId = created.roomId();
        roomService.joinRoom(roomId, "bj-b", "B", null);
        doReturn(bjState("bj-session-a", 120.0)).when(blackjackService).state("bj-session-a");
        doReturn(bjState("bj-session-b", 80.0)).when(blackjackService).state("bj-session-b");
        doReturn(bjState("fresh-session", 100.0)).when(blackjackService).state("fresh-session");
        roomService.registerPlayerSession(roomId, "bj-a", "bj-session-a");
        roomService.registerPlayerSession(roomId, "bj-b", "bj-session-b");
        roomService.markPlayerReady(roomId, "bj-a");
        roomService.markPlayerReady(roomId, "bj-b");
        GameRoom room = roomService.getRoom(roomId).orElseThrow();
        setLongField(room, "gameStartTime", System.currentTimeMillis() - 120_000);
        roomService.tickRoomPhases();
        assertThat(room.getPhase()).isEqualTo(GameRoom.RoomPhase.GAME_OVER);
        assertThat(room.getWinnerId()).isEqualTo("bj-a");
        clearInvocations(publisher);

        RoomStateResponse state = roomService.rematch(roomId, "bj-a");

        assertThat(state.roomPhase()).isEqualTo("LOBBY");
        assertThat(state.readyCount()).isZero();
        assertThat(state.allPlayersReady()).isFalse();
        assertThat(state.winnerId()).isNull();
        assertThat(state.winnerScore()).isNull();
        assertThat(state.players()).isEmpty();
        assertThat(state.playerCount()).isEqualTo(2);
        assertThat(room.getPhase()).isEqualTo(GameRoom.RoomPhase.LOBBY);
        assertThat(room.getReadyPlayers()).isEmpty();
        assertThat(room.getWinnerId()).isNull();
        assertThat(room.getGameStartTime()).isZero();
        assertThat(room.getReadyCheckStartTime()).isZero();
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publish(eq(roomId), eq(RoomEvent.PHASE_CHANGED), payload.capture());
        assertThat(((RoomStateResponse) payload.getValue()).roomPhase()).isEqualTo("LOBBY");

        // Sessions were cleared, so a fresh session can be registered and the
        // same players can ready up into a new match.
        roomService.registerPlayerSession(roomId, "bj-a", "fresh-session");
        assertThat(roomService.getRoomState(roomId).players()).hasSize(1);
        roomService.markPlayerReady(roomId, "bj-a");
        roomService.markPlayerReady(roomId, "bj-b");
        assertThat(room.getPhase()).isEqualTo(GameRoom.RoomPhase.PLAYING);
    }

    private static GameSettings mpBlackjack(int timeLimitSeconds) {
        return new GameSettings(
                GameType.BLACKJACK,
                Map.of("initialBalance", 100.0, "difficulty", "BASIC"),
                false, null, false, 2, timeLimitSeconds, false);
    }

    private static BlackjackState bjState(String sessionId, double balance) {
        return new BlackjackState(
                sessionId, RoundPhase.BETTING, RoundWinner.NONE, DealerDifficulty.BASIC,
                balance, 0.0, List.of(), 0, List.of(), null, 0, true, List.of());
    }

    private static void setLongField(GameRoom room, String name, long value) throws Exception {
        Field field = GameRoom.class.getDeclaredField(name);
        field.setAccessible(true);
        field.setLong(room, value);
    }
}
