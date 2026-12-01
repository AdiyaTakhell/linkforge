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

    // ==========================================
    // 1. Caching
    // ==========================================

    /**
     * Stores a key-value pair in Redis without expiration.
     */
    public void set(String key, String value) {
        logger.debug("Redis SET key: {}", key);
        redisTemplate.opsForValue().set(key, value);
    }

    /**
     * Stores a key-value pair in Redis with a specified time-to-live (TTL).
     */
    public void set(String key, String value, Duration timeout) {
        logger.debug("Redis SET key: {} with TTL: {} ms", key, timeout.toMillis());
        redisTemplate.opsForValue().set(key, value, timeout);
    }

    /**
     * Retrieves the value associated with the given key from Redis.
     */
    public Optional<String> get(String key) {
        String value = redisTemplate.opsForValue().get(key);
        logger.debug("Redis GET key: {} -> found: {}", key, value != null);
        return Optional.ofNullable(value);
    }

    /**
     * Checks if a key exists in Redis.
     */
    public boolean hasKey(String key) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(key));
    }

    /**
     * Deletes a key from Redis.
     */
    public boolean delete(String key) {
        logger.debug("Redis DELETE key: {}", key);
        return Boolean.TRUE.equals(redisTemplate.delete(key));
    }

    // ==========================================
    // 2. Expiration
    // ==========================================

    /**
     * Sets a timeout on the specified key. After the timeout has expired,
     * the key will automatically be deleted by Redis.
     */
    public boolean expire(String key, Duration timeout) {
        logger.debug("Redis EXPIRE key: {} for duration: {} ms", key, timeout.toMillis());
        return Boolean.TRUE.equals(redisTemplate.expire(key, timeout));
    }

    /**
     * Sets an expiration deadline on the specified key as an absolute Instant.
     */
    public boolean expireAt(String key, Instant expireAt) {
        logger.debug("Redis EXPIREAT key: {} at instant: {}", key, expireAt);
        return Boolean.TRUE.equals(redisTemplate.expireAt(key, expireAt));
    }

    /**
     * Gets the remaining time-to-live of a key in seconds.
     * Returns -1 if the key exists with no expire, and -2 if the key does not exist.
     */
    public long getExpireSeconds(String key) {
        Long ttl = redisTemplate.getExpire(key, TimeUnit.SECONDS);
        return ttl != null ? ttl : -2L;
    }

    /**
     * Gets the remaining time-to-live of a key as a Duration.
     */
    public Duration getExpire(String key) {
        Long seconds = redisTemplate.getExpire(key, TimeUnit.SECONDS);
        if (seconds == null || seconds < 0) {
            return Duration.ZERO;
        }
        return Duration.ofSeconds(seconds);
    }

    /**
     * Removes the expiration timeout from a key, turning it back into a persistent key.
     */
    public boolean persist(String key) {
        logger.debug("Redis PERSIST key: {}", key);
        return Boolean.TRUE.equals(redisTemplate.persist(key));
    }

    // ==========================================
    // 3. Atomic Operations
    // ==========================================

    /**
     * Sets key to hold string value if key does not exist (atomic SETNX).
     *
     * @return true if the key was set, false if the key already exists
     */
    public boolean setIfAbsent(String key, String value) {
        logger.debug("Redis SETNX key: {}", key);
        return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(key, value));
    }

    /**
     * Sets key to hold string value with a TTL if key does not exist (atomic SETNX with expiration).
     * Useful for distributed locks and preventing race conditions.
     *
     * @return true if the key was set, false if the key already exists
     */
    public boolean setIfAbsent(String key, String value, Duration timeout) {
        logger.debug("Redis SETNX key: {} with TTL: {} ms", key, timeout.toMillis());
        return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(key, value, timeout));
    }

    /**
     * Atomically sets key to value and returns the old value stored at key.
     */
    public Optional<String> getAndSet(String key, String value) {
        logger.debug("Redis GETSET key: {}", key);
        return Optional.ofNullable(redisTemplate.opsForValue().getAndSet(key, value));
    }

    /**
     * Atomically deletes the key only if its current value matches the expected value (CAS delete via Lua script).
     * Ideal for safe lock release.
     */
    public boolean deleteIfEquals(String key, String expectedValue) {
        String script = "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end";
        DefaultRedisScript<Long> redisScript = new DefaultRedisScript<>(script, Long.class);
        Long result = redisTemplate.execute(redisScript, Collections.singletonList(key), expectedValue);
        return result != null && result > 0;
    }

    // ==========================================
    // 4. Counters
    // ==========================================

    /**
     * Atomically increments the integer value of a key by 1.
     * If the key does not exist, it is set to 0 before performing the operation.
     *
     * @return the value of key after the increment
     */
    public long increment(String key) {
        Long val = redisTemplate.opsForValue().increment(key);
        logger.debug("Redis INCR key: {} -> {}", key, val);
        return val != null ? val : 0L;
    }

    /**
     * Atomically increments the integer value of a key by the given delta.
     *
     * @return the value of key after the increment
     */
    public long incrementBy(String key, long delta) {
        Long val = redisTemplate.opsForValue().increment(key, delta);
        logger.debug("Redis INCRBY key: {} delta: {} -> {}", key, delta, val);
        return val != null ? val : 0L;
    }

    /**
     * Atomically decrements the integer value of a key by 1.
     *
     * @return the value of key after the decrement
     */
    public long decrement(String key) {
        Long val = redisTemplate.opsForValue().decrement(key);
        logger.debug("Redis DECR key: {} -> {}", key, val);
        return val != null ? val : 0L;
    }

    /**
     * Atomically decrements the integer value of a key by the given delta.
     *
     * @return the value of key after the decrement
     */
    public long decrementBy(String key, long delta) {
        Long val = redisTemplate.opsForValue().decrement(key, delta);
        logger.debug("Redis DECRBY key: {} delta: {} -> {}", key, delta, val);
        return val != null ? val : 0L;
    }

    /**
     * Retrieves the current counter value for the given key.
     * Returns 0 if key does not exist or is not a number.
     */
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

    /**
     * Sets or resets a counter to a specific value.
     */
    public void setCounter(String key, long value) {
        logger.debug("Redis setCounter key: {} -> {}", key, value);
        redisTemplate.opsForValue().set(key, String.valueOf(value));
    }

    /**
     * Resets a counter by deleting its key.
     */
    public void resetCounter(String key) {
        logger.debug("Redis resetCounter key: {}", key);
        redisTemplate.delete(key);
    }

    // ==========================================
    // 5. Sets & Atomic Counter Drain
    // ==========================================

    /**
     * Adds one or more members to a Redis Set.
     *
     * @return the number of elements added to the set (excluding existing members)
     */
    public long addToSet(String key, String... values) {
        if (values == null || values.length == 0) {
            return 0L;
        }
        Long added = redisTemplate.opsForSet().add(key, values);
        logger.debug("Redis SADD key: {} count: {} -> added: {}", key, values.length, added);
        return added != null ? added : 0L;
    }

    /**
     * Removes one or more members from a Redis Set.
     *
     * @return the number of members removed from the set
     */
    public long removeFromSet(String key, Object... values) {
        if (values == null || values.length == 0) {
            return 0L;
        }
        Long removed = redisTemplate.opsForSet().remove(key, values);
        logger.debug("Redis SREM key: {} -> removed: {}", key, removed);
        return removed != null ? removed : 0L;
    }

    /**
     * Atomically pops up to {@code count} members from a Redis Set.
     */
    public List<String> popFromSet(String key, long count) {
        if (count <= 0) {
            return Collections.emptyList();
        }
        List<String> popped = redisTemplate.opsForSet().pop(key, count);
        logger.debug("Redis SPOP key: {} count: {} -> popped: {}", key, count, popped != null ? popped.size() : 0);
        return popped != null ? popped : Collections.emptyList();
    }

    /**
     * Atomically reads and deletes a numeric counter key via Lua script.
     * Returns 0 if the key does not exist or holds a non-numeric value.
     */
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

    /**
     * Atomically seeds the live counter if absent and {@code initialSeedIfAbsent} is provided,
     * increments both live and pending counters, and adds {@code shortCode} to the dirty set.
     *
     * @return the new live counter value
     */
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

    /**
     * Atomically increments a counter by {@code delta} only if the key currently exists in Redis.
     *
     * @return the updated counter value, or {@code null} if the key does not exist or {@code delta <= 0}
     */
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
