package com.KIRA_ZINA.backend.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.KIRA_ZINA.backend.common.exception.ResourceNotFoundException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.KIRA_ZINA.backend.blackjack.domain.BlackjackState;
import com.KIRA_ZINA.backend.blackjack.service.BlackjackSessionService;
import com.KIRA_ZINA.backend.minesweeper.service.MinesweeperSessionService;
import com.KIRA_ZINA.backend.twentyfortyeight.service.Game2048SessionService;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("GameRoomService")
class GameRoomServiceTest {

    private GameRoomService roomService;

    @BeforeEach
    void setUp() {
        BlackjackSessionService bjMock = mock(BlackjackSessionService.class);
        MinesweeperSessionService msMock = mock(MinesweeperSessionService.class);
        Game2048SessionService tfMock = mock(Game2048SessionService.class);
        when(bjMock.state(any())).thenThrow(new IllegalArgumentException("not found"));
        when(msMock.state(any())).thenThrow(new IllegalArgumentException("not found"));
        when(tfMock.state(any())).thenThrow(new IllegalArgumentException("not found"));
        roomService = new GameRoomService(bjMock, msMock, tfMock);
    }

    @Nested
    @DisplayName("Create Room")
    class CreateRoom {

        @Test
        @DisplayName("createRoom returns summary with correct fields")
        void createsRoomWithCorrectFields() {
            GameRoom.RoomSummary summary = roomService.createRoom(
                    "Test Room", GameSettings.defaultFor(GameType.BLACKJACK),
                    "owner-1", "Alice");

            assertThat(summary.roomName()).isEqualTo("Test Room");
            assertThat(summary.gameType()).isEqualTo(GameType.BLACKJACK);
            assertThat(summary.phase()).isEqualTo(GameRoom.RoomPhase.LOBBY);
            assertThat(summary.playerCount()).isEqualTo(1);
            assertThat(summary.ownerName()).isEqualTo("Alice");
            assertThat(summary.maxPlayers()).isEqualTo(4);
        }
    }

    @Nested
    @DisplayName("List Rooms")
    class ListRooms {

        @Test
        @DisplayName("listRooms returns rooms filtered by game type")
        void filtersByGameType() {
            roomService.createRoom("BJ 1", GameSettings.defaultFor(GameType.BLACKJACK), "o1", "A");
            roomService.createRoom("BJ 2", GameSettings.defaultFor(GameType.BLACKJACK), "o2", "B");
            roomService.createRoom("MS 1", GameSettings.defaultFor(GameType.MINESWEEPER), "o3", "C");

            List<GameRoom.RoomSummary> bjRooms = roomService.listRooms(GameType.BLACKJACK);
            assertThat(bjRooms).hasSize(2);

            List<GameRoom.RoomSummary> msRooms = roomService.listRooms(GameType.MINESWEEPER);
            assertThat(msRooms).hasSize(1);

            List<GameRoom.RoomSummary> tfRooms = roomService.listRooms(GameType.TWENTY_FORTY_EIGHT);
            assertThat(tfRooms).isEmpty();
        }
    }

    @Nested
    @DisplayName("Join Room")
    class JoinRoom {

        @Test
        @DisplayName("joinRoom adds player and increments count")
        void joinRoomAddsPlayer() {
            GameRoom.RoomSummary summary = roomService.createRoom(
                    "Join Test", GameSettings.defaultFor(GameType.BLACKJACK),
                    "owner-1", "Alice");

            GameRoom.RoomSummary afterJoin = roomService.joinRoom(
                    summary.roomId(), "player-2", "Bob", null);

            assertThat(afterJoin.playerCount()).isEqualTo(2);
        }

        @Test
        @DisplayName("joinRoomNonExistentThrowsResourceNotFoundException")
        void joinRoomNonExistentThrows() {
            assertThatThrownBy(() -> roomService.joinRoom("no-such-room", "p1", "X", null))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .hasMessageContaining("not found");
        }
    }

    @Nested
    @DisplayName("All Players Ready")
    class AllPlayersReady {

        @Test
        @DisplayName("empty room is never all-ready")
        void emptyRoomIsNotAllReady() {
            GameRoom room = new GameRoom("empty", "Empty", GameSettings.defaultFor(GameType.BLACKJACK), "owner");
            assertThat(room.allPlayersReady()).isFalse();
        }

        @Test
        @DisplayName("stale/non-member ready ID does not satisfy readiness")
        void staleReadyIdDoesNotCount() throws Exception {
            GameRoom room = new GameRoom("stale", "Stale", GameSettings.defaultFor(GameType.BLACKJACK), "only");
            room.addPlayer("only", "Only", false);
            readyPlayersOf(room).add("stale-non-member");

            assertThat(room.allPlayersReady()).isFalse();

            room.markReady("only");
            assertThat(room.allPlayersReady()).isTrue();
        }

        @Test
        @DisplayName("removing a ready player clears their readiness")
        void removingReadyPlayerClearsReadiness() {
            GameRoom room = new GameRoom("removal", "Removal", GameSettings.defaultFor(GameType.BLACKJACK), "solo");
            room.addPlayer("solo", "Solo", false);
            room.markReady("solo");
            assertThat(room.allPlayersReady()).isTrue();

            room.removePlayer("solo");

            assertThat(room.getReadyPlayers()).doesNotContain("solo");
            assertThat(room.allPlayersReady()).isFalse();
        }
    }

    @Nested
    @DisplayName("Mark Ready Concurrency")
    class MarkReadyConcurrency {

        @Test
        @DisplayName("concurrent ready calls for all players start the game exactly once without errors")
        void concurrentReadyCallsStartOnce() throws Exception {
            GameSettings settings = GameSettings.defaultFor(GameType.BLACKJACK);
            GameRoom.RoomSummary created =
                    roomService.createRoom("concurrent-ready", settings, "ready-a", "Alice");
            String roomId = created.roomId();
            List<String> playerIds = List.of("ready-a", "ready-b", "ready-c", "ready-d");
            for (String id : playerIds.subList(1, playerIds.size())) {
                roomService.joinRoom(roomId, id, id, null);
            }

            ExecutorService pool = Executors.newFixedThreadPool(playerIds.size());
            CyclicBarrier go = new CyclicBarrier(playerIds.size());
            ConcurrentLinkedQueue<Throwable> unexpected = new ConcurrentLinkedQueue<>();
            for (String playerId : playerIds) {
                pool.submit(() -> {
                    try {
                        go.await();
                        roomService.markPlayerReady(roomId, playerId);
                    } catch (Throwable error) {
                        unexpected.add(error);
                    }
                });
            }
            pool.shutdown();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS))
                    .as("worker threads finish in time")
                    .isTrue();

            assertThat(unexpected).isEmpty();
            GameRoom room = roomService.getRoom(roomId).orElseThrow();
            assertThat(room.getReadyPlayers()).containsExactlyInAnyOrderElementsOf(playerIds);
            assertThat(room.allPlayersReady()).isTrue();
            assertThat(room.getPhase()).isEqualTo(GameRoom.RoomPhase.PLAYING);
            assertThat(room.getGameStartTime()).isPositive();
            assertThat(roomService.getRoomState(roomId).allPlayersReady()).isTrue();
        }
    }

    @Nested
    @DisplayName("Leave Room — Auto-Cleanup")
    class LeaveRoom {

        @Test
        @DisplayName("last player leaving removes the room immediately")
        void lastPlayerLeavesRemovesRoom() {
            GameRoom.RoomSummary summary = roomService.createRoom(
                    "Cleanup Test", GameSettings.defaultFor(GameType.BLACKJACK),
                    "owner-1", "Alice");

            assertThat(roomService.getRoom(summary.roomId())).isPresent();

            boolean removed = roomService.leaveRoom("owner-1");
            assertThat(removed).isTrue();

            // Room should be gone
            assertThat(roomService.getRoom(summary.roomId())).isNotPresent();
        }

        @Test
        @DisplayName("room stays when non-last player leaves")
        void nonLastPlayerLeavesRoomStays() {
            GameRoom.RoomSummary summary = roomService.createRoom(
                    "Stay Test", GameSettings.defaultFor(GameType.BLACKJACK),
                    "owner-1", "Alice");

            roomService.joinRoom(summary.roomId(), "player-2", "Bob", null);

            boolean removed = roomService.leaveRoom("player-2");
            assertThat(removed).isFalse();

            // Room still exists with owner
            assertThat(roomService.getRoom(summary.roomId())).isPresent();
        }

        @Test
        @DisplayName("leaving with non-existent player returns false")
        void leaveNonExistentPlayerReturnsFalse() {
            roomService.createRoom(
                    "No-op Test", GameSettings.defaultFor(GameType.BLACKJACK),
                    "owner-1", "Alice");

            boolean removed = roomService.leaveRoom("no-such-player");
            assertThat(removed).isFalse();
        }
    }

    @SuppressWarnings("unchecked")
    private static Set<String> readyPlayersOf(GameRoom room) throws Exception {
        Field readyField = GameRoom.class.getDeclaredField("readyPlayers");
        readyField.setAccessible(true);
        return (Set<String>) readyField.get(room);
    }
}
