package io.github.adiyaTakhell.redis;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest
@DisplayName("Redis Service Integration Tests with Testcontainers and @ServiceConnection")
class RedisServiceTest {

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @Autowired
    private RedisService redisService;

    private String testPrefix;

    @BeforeEach
    void setUp() {
        testPrefix = "test:" + UUID.randomUUID() + ":";
    }

    @AfterEach
    void tearDown() {
        // Clean up test keys
        redisService.delete(testPrefix + "key1");
        redisService.delete(testPrefix + "expireKey");
        redisService.delete(testPrefix + "atomicKey");
        redisService.delete(testPrefix + "counterKey");
        redisService.delete(testPrefix + "concCounter");
        redisService.delete(testPrefix + "setKey");
        redisService.delete(testPrefix + "drainCounterKey");
        redisService.delete(testPrefix + "liveClickKey");
        redisService.delete(testPrefix + "pendingClickKey");
        redisService.delete(testPrefix + "liveClickKey2");
        redisService.delete(testPrefix + "pendingClickKey2");
        redisService.delete(testPrefix + "dirtySetKey");
        redisService.delete(testPrefix + "ifPresentKey");
    }

    // ==========================================
    // 1. Caching Tests
    // ==========================================

    @Test
    @DisplayName("Set and get should store and retrieve cache value")
    void testSetAndGet() {
        String key = testPrefix + "key1";
        redisService.set(key, "hello-linkforge");

        Optional<String> val = redisService.get(key);
        assertThat(val).isPresent().contains("hello-linkforge");
        assertThat(redisService.hasKey(key)).isTrue();

        redisService.delete(key);
        assertThat(redisService.hasKey(key)).isFalse();
        assertThat(redisService.get(key)).isEmpty();
    }

    // ==========================================
    // 2. Expiration Tests
    // ==========================================

    @Test
    @DisplayName("Set with TTL and Expire should enforce key expiration")
    void testExpirationAndTTL() throws InterruptedException {
        String key = testPrefix + "expireKey";
        // Set with 2-second TTL
        redisService.set(key, "temporary-val", Duration.ofSeconds(2));

        assertThat(redisService.get(key)).isPresent().contains("temporary-val");
        long ttlSeconds = redisService.getExpireSeconds(key);
        assertThat(ttlSeconds).isGreaterThan(0);

        // Sleep to let it expire
        Thread.sleep(2500);

        assertThat(redisService.get(key)).isEmpty();
        assertThat(redisService.hasKey(key)).isFalse();
    }

    @Test
    @DisplayName("ExpireAt and Persist operations modify key lifetime correctly")
    void testExpireAtAndPersist() {
        String key = testPrefix + "expireKey";
        redisService.set(key, "persist-val");

        // Expire in 60 seconds
        redisService.expireAt(key, Instant.now().plusSeconds(60));
        assertThat(redisService.getExpireSeconds(key)).isGreaterThan(0);

        // Persist removes the TTL
        redisService.persist(key);
        assertThat(redisService.getExpireSeconds(key)).isEqualTo(-1L);
    }

    // ==========================================
    // 3. Atomic Operations Tests
    // ==========================================

    @Test
    @DisplayName("SetIfAbsent (SETNX) atomically sets only if key does not exist")
    void testSetIfAbsent() {
        String key = testPrefix + "atomicKey";

        boolean first = redisService.setIfAbsent(key, "first-val");
        boolean second = redisService.setIfAbsent(key, "second-val");

        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(redisService.get(key)).contains("first-val");
    }

    @Test
    @DisplayName("GetAndSet atomically updates value and returns previous value")
    void testGetAndSet() {
        String key = testPrefix + "atomicKey";
        redisService.set(key, "initial");

        Optional<String> oldVal = redisService.getAndSet(key, "updated");
        assertThat(oldVal).isPresent().contains("initial");
        assertThat(redisService.get(key)).contains("updated");
    }

    @Test
    @DisplayName("DeleteIfEquals conditionally deletes key only when value matches")
    void testDeleteIfEquals() {
        String key = testPrefix + "atomicKey";
        redisService.set(key, "secret-token");

        boolean deletedWrong = redisService.deleteIfEquals(key, "wrong-token");
        assertThat(deletedWrong).isFalse();
        assertThat(redisService.hasKey(key)).isTrue();

        boolean deletedCorrect = redisService.deleteIfEquals(key, "secret-token");
        assertThat(deletedCorrect).isTrue();
        assertThat(redisService.hasKey(key)).isFalse();
    }

    // ==========================================
    // 4. Counters Tests
    // ==========================================

    @Test
    @DisplayName("Increment, Decrement, and IncrementBy operate atomically on counter")
    void testCounters() {
        String key = testPrefix + "counterKey";

        assertThat(redisService.getCounter(key)).isEqualTo(0L);

        long c1 = redisService.increment(key);
        assertThat(c1).isEqualTo(1L);

        long c2 = redisService.increment(key);
        assertThat(c2).isEqualTo(2L);

        long c3 = redisService.incrementBy(key, 5L);
        assertThat(c3).isEqualTo(7L);

        long c4 = redisService.decrement(key);
        assertThat(c4).isEqualTo(6L);

        long c5 = redisService.decrementBy(key, 3L);
        assertThat(c5).isEqualTo(3L);

        redisService.setCounter(key, 100L);
        assertThat(redisService.getCounter(key)).isEqualTo(100L);

        redisService.resetCounter(key);
        assertThat(redisService.getCounter(key)).isEqualTo(0L);
    }

    @Test
    @DisplayName("Concurrent increments on Redis counter are thread-safe without lost updates")
    void testConcurrentIncrements() throws Exception {
        String key = testPrefix + "concCounter";
        int concurrency = 50;
        ExecutorService executor = Executors.newFixedThreadPool(10);
        List<Callable<Long>> tasks = new ArrayList<>();

        for (int i = 0; i < concurrency; i++) {
            tasks.add(() -> redisService.increment(key));
        }

        List<Future<Long>> futures = executor.invokeAll(tasks);
        executor.shutdown();

        for (Future<Long> future : futures) {
            future.get();
        }

        assertThat(redisService.getCounter(key)).isEqualTo(concurrency);
    }

    // ==========================================
    // 5. Sets & Atomic Counter Drain Tests
    // ==========================================

    @Test
    @DisplayName("Set operations and atomic getAndDeleteCounter work safely")
    void testSetOperationsAndGetAndDeleteCounter() {
        String setKey = testPrefix + "setKey";
        String counterKey = testPrefix + "drainCounterKey";

        assertThat(redisService.addToSet(setKey, "a", "b", "c")).isEqualTo(3L);
        assertThat(redisService.addToSet(setKey, "b")).isEqualTo(0L);
        assertThat(redisService.removeFromSet(setKey, "b")).isEqualTo(1L);

        List<String> popped = redisService.popFromSet(setKey, 10);
        assertThat(popped).containsExactlyInAnyOrder("a", "c");
        assertThat(redisService.popFromSet(setKey, 10)).isEmpty();

        assertThat(redisService.getAndDeleteCounter(counterKey)).isEqualTo(0L);
        redisService.incrementBy(counterKey, 12L);
        assertThat(redisService.getAndDeleteCounter(counterKey)).isEqualTo(12L);
        assertThat(redisService.hasKey(counterKey)).isFalse();
        assertThat(redisService.getAndDeleteCounter(counterKey)).isEqualTo(0L);
    }

    @Test
    @DisplayName("Atomic incrementClickCounter Lua script and incrementByIfPresent operate atomically")
    void testIncrementClickCounterAndIncrementByIfPresent() {
        String liveKey = testPrefix + "liveClickKey";
        String pendingKey = testPrefix + "pendingClickKey";
        String dirtySetKey = testPrefix + "dirtySetKey";
        String absentKey = testPrefix + "ifPresentKey";

        assertThat(redisService.incrementByIfPresent(absentKey, 5L)).isNull();
        assertThat(redisService.hasKey(absentKey)).isFalse();

        // Cold seed (10) + 1 = 11
        long first = redisService.incrementClickCounter(liveKey, pendingKey, dirtySetKey, "codeA", 10L);
        assertThat(first).isEqualTo(11L);
        assertThat(redisService.getCounter(pendingKey)).isEqualTo(1L);

        // Warm increment -> 12, pending -> 2
        long second = redisService.incrementClickCounter(liveKey, pendingKey, dirtySetKey, "codeA", null);
        assertThat(second).isEqualTo(12L);
        assertThat(redisService.getCounter(pendingKey)).isEqualTo(2L);

        // Cold seed includes pre-existing pending delta (DB=5 + pending=2 + 1 = 8)
        String liveKey2 = testPrefix + "liveClickKey2";
        String pendingKey2 = testPrefix + "pendingClickKey2";
        redisService.incrementBy(pendingKey2, 2L);
        long seededWithPending = redisService.incrementClickCounter(liveKey2, pendingKey2, dirtySetKey, "codeB", 5L);
        assertThat(seededWithPending).isEqualTo(8L);
        assertThat(redisService.getCounter(pendingKey2)).isEqualTo(3L);

        List<String> dirtyMembers = redisService.popFromSet(dirtySetKey, 10);
        assertThat(dirtyMembers).containsExactlyInAnyOrder("codeA", "codeB");

        // Conditional incrementByIfPresent on existing key
        assertThat(redisService.incrementByIfPresent(liveKey, 5L)).isEqualTo(17L);
        assertThat(redisService.getCounter(liveKey)).isEqualTo(17L);
        assertThat(redisService.incrementByIfPresent(liveKey, 0L)).isNull();
        assertThat(redisService.getCounter(liveKey)).isEqualTo(17L);
    }
}
