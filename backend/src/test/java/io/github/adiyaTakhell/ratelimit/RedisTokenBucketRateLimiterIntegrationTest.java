package io.github.adiyaTakhell.ratelimit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest
@DisplayName("Redis Token Bucket Rate Limiter Integration Tests")
class RedisTokenBucketRateLimiterIntegrationTest {

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @Autowired
    private StringRedisTemplate redisTemplate;

    private MutableClock clock;
    private String ipPrefix;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-01T12:00:00Z"));
        ipPrefix = "198.51.100." + UUID.randomUUID().toString().substring(0, 6) + "-";
    }

    @Test
    @DisplayName("Enforces bucket capacity, sets TTL, and isolates buckets by IP")
    void tryConsume_EnforcesCapacityAndIsolatesPerIp() {
        RedisTokenBucketRateLimiter limiter = new RedisTokenBucketRateLimiter(redisTemplate, clock, 3, 1.0);
        String ipA = ipPrefix + "a";
        String ipB = ipPrefix + "b";

        assertThat(limiter.tryConsume(ipA)).satisfies(r -> {
            assertThat(r.allowed()).isTrue();
            assertThat(r.remainingTokens()).isEqualTo(2L);
        });
        assertThat(limiter.tryConsume(ipA)).satisfies(r -> {
            assertThat(r.allowed()).isTrue();
            assertThat(r.remainingTokens()).isEqualTo(1L);
        });
        assertThat(limiter.tryConsume(ipA)).satisfies(r -> {
            assertThat(r.allowed()).isTrue();
            assertThat(r.remainingTokens()).isZero();
        });

        RateLimitResult rejected = limiter.tryConsume(ipA);
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.remainingTokens()).isZero();
        assertThat(rejected.retryAfterSeconds()).isGreaterThanOrEqualTo(1L);

        // Separate IP has an independent full bucket
        RateLimitResult otherIp = limiter.tryConsume(ipB);
        assertThat(otherIp.allowed()).isTrue();
        assertThat(otherIp.remainingTokens()).isEqualTo(2L);

        // Redis key has positive TTL for cleanup
        Long ttl = redisTemplate.getExpire("rate_limit:ip:" + ipA, TimeUnit.SECONDS);
        assertThat(ttl).isNotNull().isPositive();
    }

    @Test
    @DisplayName("Refills tokens proportionally over elapsed time and caps at capacity")
    void tryConsume_RefillsTokensOverTimeAndCapsAtCapacity() {
        RedisTokenBucketRateLimiter limiter = new RedisTokenBucketRateLimiter(redisTemplate, clock, 2, 1.0);
        String ip = ipPrefix + "refill";

        // Drain bucket (2 -> 1 -> 0)
        assertThat(limiter.tryConsume(ip).allowed()).isTrue();
        assertThat(limiter.tryConsume(ip).allowed()).isTrue();
        assertThat(limiter.tryConsume(ip).allowed()).isFalse();

        // Advance 500ms -> 0.5 tokens refilled (< 1.0), still rejected
        clock.advanceMillis(500);
        assertThat(limiter.tryConsume(ip).allowed()).isFalse();

        // Advance another 500ms -> total 1.0 token refilled -> permitted
        clock.advanceMillis(500);
        RateLimitResult afterOneSecond = limiter.tryConsume(ip);
        assertThat(afterOneSecond.allowed()).isTrue();
        assertThat(afterOneSecond.remainingTokens()).isZero();

        // Advance 60s -> should cap at capacity (2), so consuming 1 leaves 1 remaining
        clock.advanceMillis(60_000);
        RateLimitResult afterLongIdle = limiter.tryConsume(ip);
        assertThat(afterLongIdle.allowed()).isTrue();
        assertThat(afterLongIdle.remainingTokens()).isEqualTo(1L);
    }

    @Test
    @DisplayName("Atomic Lua script permits exact capacity under 30-thread concurrent burst")
    void tryConsume_ConcurrentBurst_PermitsExactCapacity() throws Exception {
        long capacity = 10L;
        RedisTokenBucketRateLimiter limiter = new RedisTokenBucketRateLimiter(redisTemplate, clock, capacity, 0.0);
        String ip = ipPrefix + "concurrent";

        int threads = 30;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger allowedCount = new AtomicInteger();
        AtomicInteger rejectedCount = new AtomicInteger();

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<Void>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    RateLimitResult res = limiter.tryConsume(ip);
                    if (res.allowed()) {
                        allowedCount.incrementAndGet();
                    } else {
                        rejectedCount.incrementAndGet();
                    }
                    return null;
                }));
            }
            ready.await();
            start.countDown();
            for (Future<Void> f : futures) {
                f.get();
            }
        }

        assertThat(allowedCount.get()).isEqualTo((int) capacity);
        assertThat(rejectedCount.get()).isEqualTo(threads - (int) capacity);
    }

    private static final class MutableClock extends Clock {
        private final AtomicLong epochMillis;

        private MutableClock(Instant initial) {
            this.epochMillis = new AtomicLong(initial.toEpochMilli());
        }

        void advanceMillis(long deltaMillis) {
            epochMillis.addAndGet(deltaMillis);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(epochMillis.get());
        }

        @Override
        public long millis() {
            return epochMillis.get();
        }
    }
}
