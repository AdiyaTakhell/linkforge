package io.github.adiyaTakhell.url;

import io.github.adiyaTakhell.redis.RedisService;
import io.github.adiyaTakhell.url.dto.CreateShortUrlRequest;
import io.github.adiyaTakhell.url.dto.ShortUrlResponse;
import io.github.adiyaTakhell.url.exception.UrlExpiredException;
import io.github.adiyaTakhell.user.Role;
import io.github.adiyaTakhell.user.User;
import io.github.adiyaTakhell.user.UserRepository;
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
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest
@DisplayName("Short URL Redis Integration Tests with Testcontainers and @ServiceConnection")
class ShortUrlRedisIntegrationTest {

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @Autowired
    private ShortUrlService shortUrlService;

    @Autowired
    private RedisService redisService;

    @Autowired
    private ShortUrlRepository shortUrlRepository;

    @Autowired
    private UserRepository userRepository;

    private User testUser;

    @BeforeEach
    void setUp() {
        testUser = userRepository.save(new User("redis.test." + System.nanoTime() + "@example.com", "hash", Role.CLIENT));
    }

    @Test
    @DisplayName("Short URL creation pre-warms Redis cache with target URL and TTL")
    void testCreateShortUrl_CachesInRedisWithTtl() {
        Instant expiresAt = Instant.now().plus(Duration.ofMinutes(30));
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/cached-target", null, expiresAt);

        ShortUrlResponse response = shortUrlService.createShortUrl(request, testUser);
        String shortCode = response.shortCode();

        // Verify key exists in Redis cache
        String cacheKey = "url:target:" + shortCode;
        Optional<String> cachedUrl = redisService.get(cacheKey);
        assertThat(cachedUrl).isPresent().contains("https://example.com/cached-target");

        // Verify Redis TTL is positive and within 30 minutes
        long ttlSeconds = redisService.getExpireSeconds(cacheKey);
        assertThat(ttlSeconds).isPositive().isLessThanOrEqualTo(1800);
    }

    @Test
    @DisplayName("Redirection increments atomic Redis counter and utilizes cache")
    void testRedirect_UsesCacheAndIncrementsAtomicCounter() {
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/fast-redirect", null, null);
        ShortUrlResponse created = shortUrlService.createShortUrl(request, testUser);
        String code = created.shortCode();

        // First hit
        String url1 = shortUrlService.getOriginalUrl(code);
        assertThat(url1).isEqualTo("https://example.com/fast-redirect");

        // Second hit
        String url2 = shortUrlService.getOriginalUrl(code);
        assertThat(url2).isEqualTo("https://example.com/fast-redirect");

        // Click count via service
        long clicks = shortUrlService.getClickCount(code, testUser);
        assertThat(clicks).isEqualTo(2L);

        // Counter in Redis
        long redisCounter = redisService.getCounter("counter:clicks:" + code);
        assertThat(redisCounter).isEqualTo(2L);
    }

    @Test
    @DisplayName("Concurrent redirection requests update Redis atomic counter without lost updates")
    void testConcurrentRedirectClicks_WithRedis() throws Exception {
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/high-traffic", null, null);
        ShortUrlResponse created = shortUrlService.createShortUrl(request, testUser);
        String code = created.shortCode();

        int concurrency = 30;
        ExecutorService executor = Executors.newFixedThreadPool(10);
        List<Callable<String>> tasks = new ArrayList<>();

        for (int i = 0; i < concurrency; i++) {
            tasks.add(() -> shortUrlService.getOriginalUrl(code));
        }

        List<Future<String>> futures = executor.invokeAll(tasks);
        executor.shutdown();

        for (Future<String> future : futures) {
            assertThat(future.get()).isEqualTo("https://example.com/high-traffic");
        }

        assertThat(shortUrlService.getClickCount(code, testUser)).isEqualTo(concurrency);
        assertThat(redisService.getCounter("counter:clicks:" + code)).isEqualTo(concurrency);
    }

    @Test
    @DisplayName("Expired URL throws UrlExpiredException")
    void testExpiredUrl_ThrowsException() {
        // Create an already-expired URL directly in repository
        Long seqId = shortUrlRepository.getNextSequenceValue();
        String code = "exp-" + seqId;
        ShortUrl expiredUrl = ShortUrl.builder()
                .id(seqId)
                .shortCode(code)
                .originalUrl("https://example.com/already-expired")
                .user(testUser)
                .expiresAt(Instant.now().minusSeconds(10))
                .createdAt(Instant.now().minusSeconds(100))
                .clickCount(0L)
                .build();
        shortUrlRepository.save(expiredUrl);

        assertThatThrownBy(() -> shortUrlService.getOriginalUrl(code))
                .isInstanceOf(UrlExpiredException.class);
    }

    @Test
    @DisplayName("Redirection accumulates pending Redis deltas and batch flush persists exact count to DB")
    void testRedirect_IncrementsRedisAndBatchFlushPersistsToDb() throws Exception {
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/redis-batch-flush", null, null);
        ShortUrlResponse created = shortUrlService.createShortUrl(request, testUser);
        String code = created.shortCode();

        // 5 sequential + 20 concurrent redirects
        for (int i = 0; i < 5; i++) {
            assertThat(shortUrlService.getOriginalUrl(code)).isEqualTo("https://example.com/redis-batch-flush");
        }
        int concurrency = 20;
        ExecutorService executor = Executors.newFixedThreadPool(8);
        List<Callable<String>> tasks = new ArrayList<>();
        for (int i = 0; i < concurrency; i++) {
            tasks.add(() -> shortUrlService.getOriginalUrl(code));
        }
        for (Future<String> future : executor.invokeAll(tasks)) {
            assertThat(future.get()).isEqualTo("https://example.com/redis-batch-flush");
        }
        executor.shutdown();

        long expectedTotal = 25L;
        assertThat(redisService.getCounter("counter:clicks:" + code)).isEqualTo(expectedTotal);
        assertThat(redisService.getCounter("counter:clicks:pending:" + code)).isEqualTo(expectedTotal);
        assertThat(shortUrlRepository.findByShortCode(code).orElseThrow().getClickCount()).isEqualTo(0L);

        int flushed = shortUrlService.getClickCounter().flushClickCounts();
        assertThat(flushed).isGreaterThanOrEqualTo(1);

        assertThat(shortUrlRepository.findByShortCode(code).orElseThrow().getClickCount()).isEqualTo(expectedTotal);
        assertThat(redisService.getCounter("counter:clicks:pending:" + code)).isEqualTo(0L);
        assertThat(redisService.getCounter("counter:clicks:" + code)).isEqualTo(expectedTotal);

        // Second flush must not double-count
        shortUrlService.getClickCounter().flushClickCounts();
        assertThat(shortUrlRepository.findByShortCode(code).orElseThrow().getClickCount()).isEqualTo(expectedTotal);
    }
}
