package com.KIRA_ZINA.backend.common.store;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@DisplayName("RedisPlayerTokenStore")
class RedisPlayerTokenStoreTest {

    private StringRedisTemplate redisTemplate;
    private HashOperations<String, Object, Object> hashOps;
    private ValueOperations<String, String> valueOps;
    private RedisPlayerTokenStore store;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        hashOps = mock(HashOperations.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        store = new RedisPlayerTokenStore(redisTemplate);
    }

    @Test
    @DisplayName("put stores token in room hash, sets reverse key, and refreshes ROOM_TTL")
    void putStoresAndRefreshesTtl() {
        store.put("r-1", "p-1", "tok-1");

        verify(hashOps).put("games:room:r-1:tokens", "p-1", "tok-1");
        verify(redisTemplate).expire("games:room:r-1:tokens", RedisPlayerTokenStore.ROOM_TTL);
        verify(valueOps).set("games:player:p-1:token", "tok-1", RedisPlayerTokenStore.ROOM_TTL);
    }

    @Test
    @DisplayName("putIfAbsent inserts new token atomically and returns it")
    void putIfAbsentInsertsWhenAbsent() {
        when(hashOps.putIfAbsent("games:room:r-1:tokens", "p-1", "tok-new")).thenReturn(true);

        String result = store.putIfAbsent("r-1", "p-1", "tok-new");

        assertThat(result).isEqualTo("tok-new");
        verify(redisTemplate).expire("games:room:r-1:tokens", RedisPlayerTokenStore.ROOM_TTL);
        verify(valueOps).set("games:player:p-1:token", "tok-new", RedisPlayerTokenStore.ROOM_TTL);
    }

    @Test
    @DisplayName("putIfAbsent returns existing token and does not overwrite reverse key")
    void putIfAbsentReturnsExistingWhenPresent() {
        when(hashOps.putIfAbsent("games:room:r-1:tokens", "p-1", "tok-new")).thenReturn(false);
        when(hashOps.get("games:room:r-1:tokens", "p-1")).thenReturn("tok-old");

        String result = store.putIfAbsent("r-1", "p-1", "tok-new");

        assertThat(result).isEqualTo("tok-old");
        verify(redisTemplate).expire("games:room:r-1:tokens", RedisPlayerTokenStore.ROOM_TTL);
        verify(valueOps, never()).set(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("get and containsToken read from the room hash")
    void getAndContainsToken() {
        when(hashOps.get("games:room:r-1:tokens", "p-1")).thenReturn("tok-1");
        when(hashOps.values("games:room:r-1:tokens")).thenReturn(List.of("tok-1", "tok-2"));

        assertThat(store.get("r-1", "p-1")).isEqualTo("tok-1");
        assertThat(store.containsToken("r-1", "tok-2")).isTrue();
        assertThat(store.containsToken("r-1", "missing")).isFalse();
        assertThat(store.containsToken("r-1", "   ")).isFalse();
    }

    @Test
    @DisplayName("containsTokenForPlayer checks reverse lookup key without scanning keys")
    void containsTokenForPlayerUsesReverseKey() {
        when(valueOps.get("games:player:p-1:token")).thenReturn("tok-1");

        assertThat(store.containsTokenForPlayer("p-1", "tok-1")).isTrue();
        assertThat(store.containsTokenForPlayer("p-1", "wrong")).isFalse();
        assertThat(store.containsTokenForPlayer("p-1", "")).isFalse();
    }

    @Test
    @DisplayName("removePlayer deletes hash field and matching reverse key only")
    void removePlayerDeletesMatchingReverseKey() {
        when(hashOps.get("games:room:r-1:tokens", "p-1")).thenReturn("tok-old");
        when(valueOps.get("games:player:p-1:token")).thenReturn("tok-new");

        store.removePlayer("r-1", "p-1");

        verify(hashOps).delete("games:room:r-1:tokens", "p-1");
        verify(redisTemplate, never()).delete("games:player:p-1:token");

        when(valueOps.get("games:player:p-1:token")).thenReturn("tok-old");
        store.removePlayer("r-1", "p-1");
        verify(redisTemplate).delete("games:player:p-1:token");
    }

    @Test
    @DisplayName("removeRoom clears matching reverse keys and deletes room hash")
    void removeRoomDeletesHashAndMatchingReverseKeys() {
        when(hashOps.entries("games:room:r-1:tokens")).thenReturn(Map.of("p-1", "tok-1", "p-2", "tok-2"));
        when(valueOps.get("games:player:p-1:token")).thenReturn("tok-1");
        when(valueOps.get("games:player:p-2:token")).thenReturn("tok-other-room");

        store.removeRoom("r-1");

        verify(redisTemplate).delete("games:player:p-1:token");
        verify(redisTemplate, never()).delete("games:player:p-2:token");
        verify(redisTemplate).delete("games:room:r-1:tokens");
    }
}
