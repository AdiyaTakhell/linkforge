package io.github.adiyaTakhell.redis;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Service providing high-performance Redis operations for:
 * 1. Caching (key-value storage with eviction)
 * 2. Expiration (TTL setting, inspection, and automatic invalidation)
 * 3. Atomic operations (SETNX, GETSET, atomic CAS/delete)
 * 4. Distributed atomic counters (INCR, INCRBY, DECR)
 */
@Service
public class RedisService {

    private static final Logger logger = LoggerFactory.getLogger(RedisService.class);
    private static final DefaultRedisScript<String> GET_AND_DELETE_SCRIPT = new DefaultRedisScript<>(
            "local val = redis.call('GET', KEYS[1]); if val then redis.call('DEL', KEYS[1]); end; return val",
            String.class
    );
    private static final DefaultRedisScript<Long> INCREMENT_CLICK_SCRIPT = new DefaultRedisScript<>(
            "if ARGV[2] ~= '' and redis.call('EXISTS', KEYS[1]) == 0 then "
                    + "local pending = tonumber(redis.call('GET', KEYS[2]) or '0') or 0; "
                    + "local seed = (tonumber(ARGV[2]) or 0) + pending; "
                    + "redis.call('SETNX', KEYS[1], tostring(seed)); "
                    + "end; "
                    + "local count = redis.call('INCR', KEYS[1]); "
                    + "redis.call('INCR', KEYS[2]); "
                    + "redis.call('SADD', KEYS[3], ARGV[1]); "
                    + "return count",
            Long.class
    );
    private static final DefaultRedisScript<Long> INCREMENT_IF_PRESENT_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('EXISTS', KEYS[1]) == 1 then "
                    + "return redis.call('INCRBY', KEYS[1], tonumber(ARGV[1])); "
                    + "end; "
                    + "return nil",
            Long.class
    );

    private final StringRedisTemplate redisTemplate;

    public RedisService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public void set(String key, String value) {
        logger.debug("Redis SET key: {}", key);
        redisTemplate.opsForValue().set(key, value);
    }

    public void set(String key, String value, Duration timeout) {
        logger.debug("Redis SET key: {} with TTL: {} ms", key, timeout.toMillis());
        redisTemplate.opsForValue().set(key, value, timeout);
    }

    public Optional<String> get(String key) {
        String value = redisTemplate.opsForValue().get(key);
        logger.debug("Redis GET key: {} -> found: {}", key, value != null);
        return Optional.ofNullable(value);
    }

    public boolean hasKey(String key) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(key));
    }

    public boolean delete(String key) {
        logger.debug("Redis DELETE key: {}", key);
        return Boolean.TRUE.equals(redisTemplate.delete(key));
    }

    public boolean expire(String key, Duration timeout) {
        logger.debug("Redis EXPIRE key: {} for duration: {} ms", key, timeout.toMillis());
        return Boolean.TRUE.equals(redisTemplate.expire(key, timeout));
    }

    public boolean expireAt(String key, Instant expireAt) {
        logger.debug("Redis EXPIREAT key: {} at instant: {}", key, expireAt);
        return Boolean.TRUE.equals(redisTemplate.expireAt(key, expireAt));
    }

    // Returns -1 when the key has no TTL, and -2 when the key does not exist.
    public long getExpireSeconds(String key) {
        Long ttl = redisTemplate.getExpire(key, TimeUnit.SECONDS);
        return ttl != null ? ttl : -2L;
    }

    public Duration getExpire(String key) {
        Long seconds = redisTemplate.getExpire(key, TimeUnit.SECONDS);
        if (seconds == null || seconds < 0) {
            return Duration.ZERO;
        }
        return Duration.ofSeconds(seconds);
    }

    public boolean persist(String key) {
        logger.debug("Redis PERSIST key: {}", key);
        return Boolean.TRUE.equals(redisTemplate.persist(key));
    }

    public boolean setIfAbsent(String key, String value) {
        logger.debug("Redis SETNX key: {}", key);
        return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(key, value));
    }

    public boolean setIfAbsent(String key, String value, Duration timeout) {
        logger.debug("Redis SETNX key: {} with TTL: {} ms", key, timeout.toMillis());
        return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(key, value, timeout));
    }

    public Optional<String> getAndSet(String key, String value) {
        logger.debug("Redis GETSET key: {}", key);
        return Optional.ofNullable(redisTemplate.opsForValue().getAndSet(key, value));
    }

    // Atomic compare-and-delete via Lua script for safe distributed lock release.
    public boolean deleteIfEquals(String key, String expectedValue) {
        String script = "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end";
        DefaultRedisScript<Long> redisScript = new DefaultRedisScript<>(script, Long.class);
        Long result = redisTemplate.execute(redisScript, Collections.singletonList(key), expectedValue);
        return result != null && result > 0;
    }

    // Initializes missing key to 0 before incrementing.
    public long increment(String key) {
        Long val = redisTemplate.opsForValue().increment(key);
        logger.debug("Redis INCR key: {} -> {}", key, val);
        return val != null ? val : 0L;
    }

    public long incrementBy(String key, long delta) {
        Long val = redisTemplate.opsForValue().increment(key, delta);
        logger.debug("Redis INCRBY key: {} delta: {} -> {}", key, delta, val);
        return val != null ? val : 0L;
    }

    public long decrement(String key) {
        Long val = redisTemplate.opsForValue().decrement(key);
        logger.debug("Redis DECR key: {} -> {}", key, val);
        return val != null ? val : 0L;
    }

    public long decrementBy(String key, long delta) {
        Long val = redisTemplate.opsForValue().decrement(key, delta);
        logger.debug("Redis DECRBY key: {} delta: {} -> {}", key, delta, val);
        return val != null ? val : 0L;
    }

    // Returns 0 when the key does not exist or holds a non-numeric value.
    public long getCounter(String key) {
        String val = redisTemplate.opsForValue().get(key);
        if (val == null) {
            return 0L;
        }
        try {
            return Long.parseLong(val.trim());
        } catch (NumberFormatException e) {
            logger.warn("Key '{}' has non-numeric value '{}'", key, val);
            return 0L;
        }
    }

    public void setCounter(String key, long value) {
        logger.debug("Redis setCounter key: {} -> {}", key, value);
        redisTemplate.opsForValue().set(key, String.valueOf(value));
    }

    public void resetCounter(String key) {
        logger.debug("Redis resetCounter key: {}", key);
        redisTemplate.delete(key);
    }

    public long addToSet(String key, String... values) {
        if (values == null || values.length == 0) {
            return 0L;
        }
        Long added = redisTemplate.opsForSet().add(key, values);
        logger.debug("Redis SADD key: {} count: {} -> added: {}", key, values.length, added);
        return added != null ? added : 0L;
    }

    public long removeFromSet(String key, Object... values) {
        if (values == null || values.length == 0) {
            return 0L;
        }
        Long removed = redisTemplate.opsForSet().remove(key, values);
        logger.debug("Redis SREM key: {} -> removed: {}", key, removed);
        return removed != null ? removed : 0L;
    }

    public List<String> popFromSet(String key, long count) {
        if (count <= 0) {
            return Collections.emptyList();
        }
        List<String> popped = redisTemplate.opsForSet().pop(key, count);
        logger.debug("Redis SPOP key: {} count: {} -> popped: {}", key, count, popped != null ? popped.size() : 0);
        return popped != null ? popped : Collections.emptyList();
    }

    // Atomic Lua get-and-delete; returns 0 when absent or non-numeric.
    public long getAndDeleteCounter(String key) {
        String val = redisTemplate.execute(GET_AND_DELETE_SCRIPT, Collections.singletonList(key));
        if (val == null || val.isBlank()) {
            return 0L;
        }
        try {
            return Long.parseLong(val.trim());
        } catch (NumberFormatException e) {
            logger.warn("Key '{}' has non-numeric value '{}' during getAndDeleteCounter", key, val);
            return 0L;
        }
    }

    // Atomically seeds liveKey if absent, increments liveKey and pendingKey, and marks shortCode dirty.
    public long incrementClickCounter(
            String liveKey,
            String pendingKey,
            String dirtySetKey,
            String shortCode,
            Long initialSeedIfAbsent) {
        String seedArg = initialSeedIfAbsent != null ? String.valueOf(initialSeedIfAbsent) : "";
        Long val = redisTemplate.execute(
                INCREMENT_CLICK_SCRIPT,
                List.of(liveKey, pendingKey, dirtySetKey),
                shortCode,
                seedArg
        );
        if (val == null) {
            throw new IllegalStateException("Redis incrementClickCounter returned null for key: " + liveKey);
        }
        logger.debug("Redis atomic click increment key: {} -> {}", liveKey, val);
        return val;
    }

    // Returns null if key is absent or delta <= 0.
    public Long incrementByIfPresent(String key, long delta) {
        if (delta <= 0) {
            return null;
        }
        Long val = redisTemplate.execute(
                INCREMENT_IF_PRESENT_SCRIPT,
                Collections.singletonList(key),
                String.valueOf(delta)
        );
        logger.debug("Redis INCRBY_IF_PRESENT key: {} delta: {} -> {}", key, delta, val);
        return val;
    }
}
