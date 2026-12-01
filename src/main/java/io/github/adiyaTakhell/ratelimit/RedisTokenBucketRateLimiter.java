package io.github.adiyaTakhell.ratelimit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.util.Collections;
import java.util.List;

/**
 * Redis-backed per-client Token Bucket rate limiter using an atomic Lua script.
 * Fails open gracefully if Redis is unavailable so core traffic is not disrupted.
 */
@Service
public class RedisTokenBucketRateLimiter implements RateLimiter {

    private static final Logger logger = LoggerFactory.getLogger(RedisTokenBucketRateLimiter.class);
    private static final String KEY_PREFIX = "rate_limit:ip:";
    private static final long DEFAULT_FIXED_TTL_SECONDS = 3600L;
    private static final long MIN_TTL_SECONDS = 60L;

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> TOKEN_BUCKET_SCRIPT = new DefaultRedisScript<>(
            "local key = KEYS[1]\n"
                    + "local capacity = tonumber(ARGV[1])\n"
                    + "local refill_rate = tonumber(ARGV[2])\n"
                    + "local now_ms = tonumber(ARGV[3])\n"
                    + "local requested = tonumber(ARGV[4])\n"
                    + "local ttl_seconds = tonumber(ARGV[5])\n"
                    + "local bucket = redis.call('HMGET', key, 'tokens', 'last_refill_ms')\n"
                    + "local tokens = tonumber(bucket[1])\n"
                    + "local last_refill_ms = tonumber(bucket[2])\n"
                    + "if tokens == nil or last_refill_ms == nil then\n"
                    + "    tokens = capacity\n"
                    + "    last_refill_ms = now_ms\n"
                    + "else\n"
                    + "    local elapsed_ms = math.max(0, now_ms - last_refill_ms)\n"
                    + "    if elapsed_ms > 0 and refill_rate > 0 then\n"
                    + "        local refilled = (elapsed_ms / 1000.0) * refill_rate\n"
                    + "        tokens = math.min(capacity, tokens + refilled)\n"
                    + "    end\n"
                    + "    last_refill_ms = math.max(last_refill_ms, now_ms)\n"
                    + "end\n"
                    + "local allowed = 0\n"
                    + "local retry_after_ms = 0\n"
                    + "if tokens >= requested then\n"
                    + "    tokens = tokens - requested\n"
                    + "    allowed = 1\n"
                    + "else\n"
                    + "    if refill_rate > 0 then\n"
                    + "        retry_after_ms = math.ceil(((requested - tokens) / refill_rate) * 1000.0)\n"
                    + "    else\n"
                    + "        retry_after_ms = ttl_seconds * 1000\n"
                    + "    end\n"
                    + "end\n"
                    + "redis.call('HSET', key, 'tokens', string.format('%.6f', tokens), 'last_refill_ms', tostring(last_refill_ms))\n"
                    + "if ttl_seconds > 0 then\n"
                    + "    redis.call('EXPIRE', key, ttl_seconds)\n"
                    + "end\n"
                    + "return {allowed, math.floor(tokens), retry_after_ms}",
            List.class
    );

    private final StringRedisTemplate redisTemplate;
    private final Clock clock;
    private final long capacity;
    private final double refillRatePerSecond;
    private final long bucketTtlSeconds;

    @Autowired
    public RedisTokenBucketRateLimiter(
            @Autowired(required = false) StringRedisTemplate redisTemplate,
            @Autowired(required = false) Clock clock,
            @Value("${app.rate-limit.capacity:5}") long capacity,
            @Value("${app.rate-limit.refill-rate:5}") double refillRatePerSecond
    ) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Rate limit capacity must be positive: " + capacity);
        }
        if (Double.isNaN(refillRatePerSecond) || Double.isInfinite(refillRatePerSecond) || refillRatePerSecond < 0) {
            throw new IllegalArgumentException("Rate limit refill-rate must be a non-negative finite number: " + refillRatePerSecond);
        }
        this.redisTemplate = redisTemplate;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.capacity = capacity;
        this.refillRatePerSecond = refillRatePerSecond;
        this.bucketTtlSeconds = computeBucketTtlSeconds(capacity, refillRatePerSecond);
    }

    public RedisTokenBucketRateLimiter(
            StringRedisTemplate redisTemplate,
            long capacity,
            double refillRatePerSecond
    ) {
        this(redisTemplate, Clock.systemUTC(), capacity, refillRatePerSecond);
    }

    @Override
    public RateLimitResult tryConsume(String clientKey) {
        if (redisTemplate == null) {
            logger.debug("RedisTemplate is not configured; failing open for rate limit check");
            return RateLimitResult.permit(capacity);
        }

        String normalizedKey = StringUtils.hasText(clientKey) ? clientKey.trim() : "unknown";
        String redisKey = KEY_PREFIX + normalizedKey;
        long nowMs = clock.millis();

        try {
            @SuppressWarnings("unchecked")
            List<Object> result = redisTemplate.execute(
                    TOKEN_BUCKET_SCRIPT,
                    Collections.singletonList(redisKey),
                    String.valueOf(capacity),
                    String.valueOf(refillRatePerSecond),
                    String.valueOf(nowMs),
                    "1",
                    String.valueOf(bucketTtlSeconds)
            );

            if (result == null || result.size() < 3) {
                logger.warn("Unexpected null/short response from Redis rate limit script for '{}'; failing open", normalizedKey);
                return RateLimitResult.permit(capacity);
            }

            long allowed = toLong(result.get(0));
            long remaining = toLong(result.get(1));
            long retryAfterMs = toLong(result.get(2));

            if (allowed == 1L) {
                return RateLimitResult.permit(remaining);
            }
            return RateLimitResult.reject(remaining, retryAfterMs);
        } catch (Exception ex) {
            logger.warn("Redis rate limit evaluation failed for '{}'; failing open: {}", normalizedKey, ex.getMessage());
            return RateLimitResult.permit(capacity);
        }
    }

    @Override
    public long getCapacity() {
        return capacity;
    }

    public double getRefillRatePerSecond() {
        return refillRatePerSecond;
    }

    private static long computeBucketTtlSeconds(long capacity, double refillRatePerSecond) {
        if (refillRatePerSecond <= 0.0) {
            return DEFAULT_FIXED_TTL_SECONDS;
        }
        long fullRefillSeconds = (long) Math.ceil((capacity / refillRatePerSecond) * 2.0);
        return Math.max(MIN_TTL_SECONDS, fullRefillSeconds);
    }

    private static long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return Long.parseLong(String.valueOf(value));
    }
}
