package io.github.adiyaTakhell.url;

import io.github.adiyaTakhell.redis.RedisService;
import io.github.adiyaTakhell.user.Role;
import io.github.adiyaTakhell.user.User;
import io.github.adiyaTakhell.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.NestedTestConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

@SpringBootTest
class ClickCountConcurrencyTest {

    @Autowired
    private ShortUrlService shortUrlService;

    @Autowired
    private ShortUrlRepository shortUrlRepository;

    @Autowired
    private UserRepository userRepository;

    private User testUser;

    @BeforeEach
    void setUp() {
        testUser = userRepository.save(new User("click.concurrency." + System.nanoTime() + "@example.com", "hash", Role.CLIENT));
    }

    @Test
    @DisplayName("Concurrent redirection clicks update atomic counter and DB count safely without lost updates")
    void testConcurrentClicks_AtomicCounterSafe() throws Exception {
        Long seqId = shortUrlRepository.getNextSequenceValue();
        String code = "conc-" + seqId;
        shortUrlService.getClickCounter().evict(code);
        shortUrlService.evictCache(code);
        ShortUrl url = ShortUrl.builder()
                .id(seqId)
                .shortCode(code)
                .originalUrl("https://example.com/concurrent-test")
                .user(testUser)
                .clickCount(0L)
                .build();
        shortUrlRepository.save(url);

        int concurrency = 25;
        ExecutorService executor = Executors.newFixedThreadPool(concurrency);
        List<Callable<String>> tasks = new ArrayList<>();

        for (int i = 0; i < concurrency; i++) {
            tasks.add(() -> shortUrlService.getOriginalUrl(code));
        }

        List<Future<String>> futures = executor.invokeAll(tasks);
        executor.shutdown();

        for (Future<String> future : futures) {
            String destination = future.get();
            assertThat(destination).isEqualTo("https://example.com/concurrent-test");
        }

        // Verify click count via service (live counter)
        long clicksFromService = shortUrlService.getClickCount(code, testUser);
        assertThat(clicksFromService).isEqualTo(concurrency);

        // Verify redirect path did not write synchronously to DB
        ShortUrl preFlush = shortUrlRepository.findByShortCode(code).orElseThrow();
        assertThat(preFlush.getClickCount()).isEqualTo(0L);

        // Flush pending deltas in batch and verify DB persistence
        int flushed = shortUrlService.getClickCounter().flushClickCounts();
        assertThat(flushed).isGreaterThanOrEqualTo(1);

        ShortUrl found = shortUrlRepository.findByShortCode(code).orElseThrow();
        assertThat(found.getClickCount()).isEqualTo(concurrency);

        // Second flush must not double-count
        shortUrlService.getClickCounter().flushClickCounts();
        ShortUrl afterSecondFlush = shortUrlRepository.findByShortCode(code).orElseThrow();
        assertThat(afterSecondFlush.getClickCount()).isEqualTo(concurrency);

        // Verify atomic counter instance
        AtomicLong atomicCounter = shortUrlService.getClickCounter().getAtomicCounter(code);
        assertThat(atomicCounter.get()).isEqualTo(concurrency);
    }

    @Nested
    @NestedTestConfiguration(NestedTestConfiguration.EnclosingConfiguration.OVERRIDE)
    @SpringBootTest(properties = {
            "spring.datasource.hikari.maximum-pool-size=2",
            "spring.datasource.hikari.connection-timeout=500",
            "spring.datasource.url=jdbc:h2:mem:hikari_isolation_db;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE"
    })
    @DirtiesContext
    class RedisOutageHikariIsolationTest {

        @Autowired
        private ShortUrlService isolatedShortUrlService;

        @Autowired
        private ShortUrlRepository isolatedShortUrlRepository;

        @Autowired
        private UserRepository isolatedUserRepository;

        @MockitoBean
        private RedisService mockedRedisService;

        @Test
        @DisplayName("Slow/failing Redis calls never hold Hikari connections under tight pool limits (pool=2, timeout=500ms, 6 concurrent threads)")
        void getOriginalUrl_AndGetClickCount_NeverHoldHikariConnectionsAcrossSlowFailingRedisCalls() throws Exception {
            User owner = isolatedUserRepository.save(
                    new User("hikari.isolation." + System.nanoTime() + "@example.com", "hash", Role.CLIENT));
            Long seqId = isolatedShortUrlRepository.getNextSequenceValue();
            String code = "hikari-" + seqId;
            isolatedShortUrlService.getClickCounter().evict(code);
            isolatedShortUrlRepository.save(ShortUrl.builder()
                    .id(seqId)
                    .shortCode(code)
                    .originalUrl("https://example.com/hikari-isolated")
                    .user(owner)
                    .clickCount(0L)
                    .build());

            when(mockedRedisService.get(anyString())).thenAnswer(invocation -> {
                Thread.sleep(300L);
                throw new RuntimeException("Simulated slow Redis get");
            });
            when(mockedRedisService.hasKey(anyString())).thenAnswer(invocation -> {
                Thread.sleep(300L);
                throw new RuntimeException("Simulated slow Redis hasKey");
            });
            doAnswer(invocation -> {
                Thread.sleep(300L);
                throw new RuntimeException("Simulated slow Redis set");
            }).when(mockedRedisService).set(anyString(), anyString(), any(Duration.class));

            int threads = 6;
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService executor = Executors.newFixedThreadPool(threads);
            List<Future<String>> redirectFutures = new ArrayList<>();

            for (int i = 0; i < threads; i++) {
                redirectFutures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return isolatedShortUrlService.getOriginalUrl(code);
                }));
            }
            ready.await();
            start.countDown();

            for (Future<String> future : redirectFutures) {
                assertThat(future.get()).isEqualTo("https://example.com/hikari-isolated");
            }

            // Also verify concurrent getClickCount does not hold Hikari connections across slow Redis hasKey
            CountDownLatch countReady = new CountDownLatch(threads);
            CountDownLatch countStart = new CountDownLatch(1);
            List<Future<Long>> countFutures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                countFutures.add(executor.submit(() -> {
                    countReady.countDown();
                    countStart.await();
                    return isolatedShortUrlService.getClickCount(code, owner);
                }));
            }
            countReady.await();
            countStart.countDown();

            for (Future<Long> future : countFutures) {
                assertThat(future.get()).isEqualTo((long) threads);
            }
            executor.shutdown();

            assertThat(isolatedShortUrlService.getClickCounter().flushClickCounts()).isGreaterThanOrEqualTo(1);
            assertThat(isolatedShortUrlRepository.findByShortCode(code).orElseThrow().getClickCount())
                    .isEqualTo((long) threads);
        }
    }
}
