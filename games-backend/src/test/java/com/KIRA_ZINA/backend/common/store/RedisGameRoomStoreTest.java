package com.KIRA_ZINA.backend.common.store;

import com.KIRA_ZINA.backend.common.GameRoom;
import com.KIRA_ZINA.backend.common.GameSettings;
import com.KIRA_ZINA.backend.common.GameType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@DisplayName("RedisGameRoomStore")
class RedisGameRoomStoreTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private HashOperations<String, Object, Object> hashOps;
    private SetOperations<String, String> setOps;
    private ObjectMapper objectMapper;
    private RedisGameRoomStore store;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        hashOps = mock(HashOperations.class);
        setOps = mock(SetOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        when(redisTemplate.opsForSet()).thenReturn(setOps);
        objectMapper = new ObjectMapper().findAndRegisterModules();
        store = new RedisGameRoomStore(redisTemplate, objectMapper);
    }

    @Test
    @DisplayName("save writes JSON GameRoomSnapshot with appropriate TTL and indexes roomId in set")
    void saveAndFindRoundTrip() throws Exception {
        GameSettings settings = new GameSettings(
                GameType.MINESWEEPER, Map.of("rows", 9, "cols", 9, "mines", 10),
                false, null, false, 2, 60, false);
        GameRoom room = new GameRoom("r-1", "Test Room", settings, "p-1");
        room.addPlayer("p-1", "Alice", false);
        room.addSpectator("s-1", "Spec");
        room.markReady("p-1");
        room.startGame();
        room.finishGame("p-1", 42);

        store.save(room);

        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOps).set(eq("games:room:r-1"), jsonCaptor.capture(), eq(Duration.ofHours(2)));
        verify(setOps).add("games:rooms:ids", "r-1");

        when(valueOps.get("games:room:r-1")).thenReturn(jsonCaptor.getValue());
        Optional<GameRoom> loaded = store.findById("r-1");
        assertThat(loaded).isPresent();
        GameRoom restored = loaded.get();
        assertThat(restored.getRoomId()).isEqualTo("r-1");
        assertThat(restored.getRoomName()).isEqualTo("Test Room");
        assertThat(restored.getOwnerId()).isEqualTo("p-1");
        assertThat(restored.getPhase()).isEqualTo(GameRoom.RoomPhase.GAME_OVER);
        assertThat(restored.getWinnerId()).isEqualTo("p-1");
        assertThat(restored.getWinnerScore()).isEqualTo(42);
        assertThat(restored.getPlayer("p-1").name()).isEqualTo("Alice");
        assertThat(restored.getSpectators()).hasSize(1);
        assertThat(restored.getReadyPlayers()).containsExactly("p-1");
    }

    @Test
    @DisplayName("save applies 10m TTL for solo rooms and 5m TTL for empty multiplayer rooms")
    void saveUsesExpectedTtls() {
        GameSettings solo = new GameSettings(GameType.TWENTY_FORTY_EIGHT, Map.of(), false, null, false, 1, 0, true);
        GameRoom soloRoom = new GameRoom("r-solo", "Solo", solo, "p-1");
        soloRoom.addPlayer("p-1", "Alice", false);
        store.save(soloRoom);
        verify(valueOps).set(eq("games:room:r-solo"), anyString(), eq(Duration.ofMinutes(10)));

        GameSettings multi = new GameSettings(GameType.TWENTY_FORTY_EIGHT, Map.of(), false, null, false, 2, 60, false);
        GameRoom emptyRoom = new GameRoom("r-empty", "Empty", multi, "p-1");
        store.save(emptyRoom);
        verify(valueOps).set(eq("games:room:r-empty"), anyString(), eq(Duration.ofMinutes(5)));
    }

    @Test
    @DisplayName("putPlayerToRoomIfAbsent uses SETNX with 2h TTL and returns null on claim or existing roomId")
    void atomicPlayerToRoomClaim() {
        when(valueOps.setIfAbsent("games:player:p-1:room", "r-1", Duration.ofHours(2))).thenReturn(true);
        assertThat(store.putPlayerToRoomIfAbsent("p-1", "r-1")).isNull();

        when(valueOps.setIfAbsent("games:player:p-1:room", "r-2", Duration.ofHours(2))).thenReturn(false);
        when(valueOps.get("games:player:p-1:room")).thenReturn("r-1");
        assertThat(store.putPlayerToRoomIfAbsent("p-1", "r-2")).isEqualTo("r-1");
    }

    @Test
    @DisplayName("session mappings maintain hash + reverse index with 2h TTL")
    void sessionMappingsAndReverseIndex() {
        store.setPlayerSession("r-1", "p-1", "sess-1");
        verify(hashOps).put("games:room:r-1:sessions", "p-1", "sess-1");
        verify(redisTemplate).expire("games:room:r-1:sessions", Duration.ofHours(2));
        verify(valueOps).set("games:session:sess-1:room", "r-1", Duration.ofHours(2));

        when(valueOps.get("games:session:sess-1:room")).thenReturn("r-1");
        assertThat(store.findRoomBySessionId("sess-1")).isEqualTo("r-1");
    }

    @Test
    @DisplayName("deleteById cleans sessions, reverse index, room key, and index set")
    void deleteByIdCleansAllKeys() {
        when(hashOps.entries("games:room:r-1:sessions")).thenReturn(Map.of("p-1", "sess-1"));
        when(valueOps.get("games:session:sess-1:room")).thenReturn("r-1");

        store.deleteById("r-1");

        verify(redisTemplate).delete("games:session:sess-1:room");
        verify(redisTemplate).delete("games:room:r-1:sessions");
        verify(redisTemplate).delete("games:room:r-1");
        verify(setOps).remove("games:rooms:ids", "r-1");
    }

    @Test
    @DisplayName("findAll prunes expired room IDs lazily from index set")
    void findAllPrunesExpiredIds() {
        when(setOps.members("games:rooms:ids")).thenReturn(Set.of("r-gone"));
        when(valueOps.get("games:room:r-gone")).thenReturn(null);

        assertThat(store.findAll()).isEmpty();
        verify(setOps).remove("games:rooms:ids", "r-gone");
    }
}
