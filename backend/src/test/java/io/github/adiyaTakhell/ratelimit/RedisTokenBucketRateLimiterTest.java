package io.github.adiyaTakhell.ratelimit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RedisTokenBucketRateLimiterTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    private final Clock fixedClock = Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneOffset.UTC);

    @Test
    @DisplayName("Rejects invalid capacity or refill rate in constructor")
    void constructor_InvalidConfig_ThrowsException() {
        assertThatThrownBy(() -> new RedisTokenBucketRateLimiter(redisTemplate, fixedClock, 0, 5.0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RedisTokenBucketRateLimiter(redisTemplate, fixedClock, 10, -1.0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RedisTokenBucketRateLimiter(redisTemplate, fixedClock, 10, Double.NaN))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Fails open gracefully when StringRedisTemplate is null")
    void tryConsume_NullRedisTemplate_FailsOpen() {
        RedisTokenBucketRateLimiter limiter = new RedisTokenBucketRateLimiter(null, fixedClock, 25, 5.0);

        RateLimitResult result = limiter.tryConsume("192.0.2.1");

        assertThat(result.allowed()).isTrue();
        assertThat(result.remainingTokens()).isEqualTo(25L);
        assertThat(result.retryAfterSeconds()).isZero();
    }

    @Test
    @DisplayName("Fails open gracefully when Redis throws an exception")
    void tryConsume_RedisException_FailsOpen() {
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any(), any(), any()))
                .thenThrow(new QueryTimeoutException("Redis connection timed out"));

        RedisTokenBucketRateLimiter limiter = new RedisTokenBucketRateLimiter(redisTemplate, fixedClock, 15, 2.0);

        RateLimitResult result = limiter.tryConsume("192.0.2.2");

        assertThat(result.allowed()).isTrue();
        assertThat(result.remainingTokens()).isEqualTo(15L);
    }

    @Test
    @DisplayName("Fails open gracefully when Lua script returns null or malformed result")
    void tryConsume_UnexpectedScriptResult_FailsOpen() {
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any(), any(), any()))
                .thenReturn(null);

        RedisTokenBucketRateLimiter limiter = new RedisTokenBucketRateLimiter(redisTemplate, fixedClock, 10, 1.0);

        RateLimitResult result = limiter.tryConsume("192.0.2.3");

        assertThat(result.allowed()).isTrue();
        assertThat(result.remainingTokens()).isEqualTo(10L);
    }

    @Test
    @DisplayName("Maps permitted and rejected Lua script responses accurately")
    void tryConsume_MapsAllowedAndRejectedResponses() {
        when(redisTemplate.execute(
                any(RedisScript.class),
                eq(List.of("rate_limit:ip:203.0.113.5")),
                eq("5"),
                eq("2.0"),
                eq(String.valueOf(fixedClock.millis())),
                eq("1"),
                eq("60")
        )).thenReturn(List.of(1L, 4L, 0L), List.of(0L, 0L, 1200L));

        RedisTokenBucketRateLimiter limiter = new RedisTokenBucketRateLimiter(redisTemplate, fixedClock, 5, 2.0);

        RateLimitResult permitted = limiter.tryConsume(" 203.0.113.5 ");
        assertThat(permitted.allowed()).isTrue();
        assertThat(permitted.remainingTokens()).isEqualTo(4L);
        assertThat(permitted.retryAfterSeconds()).isZero();

        RateLimitResult rejected = limiter.tryConsume("203.0.113.5");
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.remainingTokens()).isZero();
        assertThat(rejected.retryAfterSeconds()).isEqualTo(2L);

        verify(redisTemplate, org.mockito.Mockito.times(2))
                .execute(any(RedisScript.class), eq(List.of("rate_limit:ip:203.0.113.5")),
                        eq("5"), eq("2.0"), eq(String.valueOf(fixedClock.millis())), eq("1"), eq("60"));
    }
}
