package com.KIRA_ZINA.backend.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@DisplayName("RedisRateLimiter")
class RedisRateLimiterTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private RedisRateLimiter limiter;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        limiter = new RedisRateLimiter(redisTemplate, 3L, 60L, () -> 125L); // windowEpoch = 2
    }

    @Test
    @DisplayName("allows requests up to the limit and sets TTL on first hit only")
    void allowsUnderLimitAndSetsTtlOnce() {
        when(valueOps.increment("games:ratelimit:10.0.0.1:2"))
                .thenReturn(1L, 2L, 3L);

        assertThat(limiter.tryConsume("10.0.0.1")).isTrue();
        assertThat(limiter.tryConsume("10.0.0.1")).isTrue();
        assertThat(limiter.tryConsume("10.0.0.1")).isTrue();

        verify(redisTemplate, times(1)).expire("games:ratelimit:10.0.0.1:2", Duration.ofSeconds(60));
    }

    @Test
    @DisplayName("rejects requests over the limit")
    void rejectsOverLimit() {
        when(valueOps.increment("games:ratelimit:10.0.0.2:2")).thenReturn(4L);

        assertThat(limiter.tryConsume("10.0.0.2")).isFalse();
        verify(redisTemplate, never()).expire(anyString(), any());
    }

    @Test
    @DisplayName("fails open when Redis throws an exception")
    void failsOpenOnRedisError() {
        when(valueOps.increment("games:ratelimit:10.0.0.3:2"))
                .thenThrow(new RuntimeException("redis unavailable"));

        assertThat(limiter.tryConsume("10.0.0.3")).isTrue();
    }
}
