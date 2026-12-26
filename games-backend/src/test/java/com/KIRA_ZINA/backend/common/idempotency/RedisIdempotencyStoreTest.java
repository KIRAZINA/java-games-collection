package com.KIRA_ZINA.backend.common.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@DisplayName("RedisIdempotencyStore")
class RedisIdempotencyStoreTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private ObjectMapper objectMapper;
    private RedisIdempotencyStore store;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        objectMapper = new ObjectMapper();
        store = new RedisIdempotencyStore(redisTemplate, objectMapper);
    }

    @Test
    @DisplayName("put serializes Reservation JSON under games:idemp:{fullKey} with 10m TTL")
    void putSerializesWithTtl() throws Exception {
        IdempotencyService.Reservation res = new IdempotencyService.Reservation("COMPLETED", 200, "{\"ok\":true}");

        store.put("rooms:rematch:r1:p1:k1", res);

        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOps).set(
                eq("games:idemp:rooms:rematch:r1:p1:k1"),
                jsonCaptor.capture(),
                eq(Duration.ofMinutes(10)));
        IdempotencyService.Reservation roundTrip =
                objectMapper.readValue(jsonCaptor.getValue(), IdempotencyService.Reservation.class);
        assertThat(roundTrip.state).isEqualTo("COMPLETED");
        assertThat(roundTrip.status).isEqualTo(200);
        assertThat(roundTrip.body).isEqualTo("{\"ok\":true}");
        assertThat(roundTrip.createdAt).isEqualTo(res.createdAt);
        assertThat(roundTrip.latch).isNull();
    }

    @Test
    @DisplayName("putIfAbsent uses SET NX with TTL and returns null when inserted")
    void putIfAbsentReturnsNullWhenInserted() {
        IdempotencyService.Reservation pending = new IdempotencyService.Reservation("PENDING");
        when(valueOps.setIfAbsent(eq("games:idemp:k1"), anyString(), eq(Duration.ofMinutes(10))))
                .thenReturn(true);

        assertThat(store.putIfAbsent("k1", pending)).isNull();
    }

    @Test
    @DisplayName("putIfAbsent returns deserialized existing reservation when key already exists")
    void putIfAbsentReturnsExisting() throws Exception {
        IdempotencyService.Reservation existing =
                new IdempotencyService.Reservation("COMPLETED", 201, "{\"id\":\"r-1\"}", 123456L);
        String json = objectMapper.writeValueAsString(existing);
        when(valueOps.setIfAbsent(eq("games:idemp:k1"), anyString(), eq(Duration.ofMinutes(10))))
                .thenReturn(false);
        when(valueOps.get("games:idemp:k1")).thenReturn(json);

        IdempotencyService.Reservation result =
                store.putIfAbsent("k1", new IdempotencyService.Reservation("PENDING"));

        assertThat(result).isNotNull();
        assertThat(result.state).isEqualTo("COMPLETED");
        assertThat(result.status).isEqualTo(201);
        assertThat(result.body).isEqualTo("{\"id\":\"r-1\"}");
        assertThat(result.createdAt).isEqualTo(123456L);
    }

    @Test
    @DisplayName("get handles missing and malformed JSON gracefully, remove deletes key")
    void getAndRemove() {
        when(valueOps.get("games:idemp:missing")).thenReturn(null);
        when(valueOps.get("games:idemp:bad")).thenReturn("{not-json");

        assertThat(store.get("missing")).isNull();
        assertThat(store.get("bad")).isNull();

        store.remove("k1");
        verify(redisTemplate).delete("games:idemp:k1");
    }
}
