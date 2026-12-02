package io.github.adiyaTakhell.url;

import io.github.adiyaTakhell.user.Role;
import io.github.adiyaTakhell.user.User;
import io.github.adiyaTakhell.user.UserRepository;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.NestedTestConfiguration;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class ClickCountBatchFlushIntegrationTest {

    @Autowired
    private ShortUrlService shortUrlService;

    @Autowired
    private ShortUrlRepository shortUrlRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private User testUser;

    @BeforeEach
    void setUp() {
        testUser = userRepository.save(new User("batch.flush." + System.nanoTime() + "@example.com", "hash", Role.CLIENT));
    }

    private ShortUrl createPersistedShortUrl(String prefix) {
        Long seqId = shortUrlRepository.getNextSequenceValue();
        String code = prefix + "-" + seqId;
        shortUrlService.evictCache(code);
        ShortUrl url = ShortUrl.builder()
                .id(seqId)
                .shortCode(code)
                .originalUrl("https://example.com/" + code)
                .user(testUser)
                .clickCount(0L)
                .build();
        return shortUrlRepository.save(url);
    }

    @Test
    @DisplayName("getOriginalUrl executes zero Hibernate UPDATE statements on redirect path until batch flush")
    void getOriginalUrl_ExecutesZeroUpdateStatementsOnRedirect() {
        ShortUrl created = createPersistedShortUrl("zero-upd");
        String code = created.getShortCode();

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();

        for (int i = 0; i < 10; i++) {
            assertThat(shortUrlService.getOriginalUrl(code)).isEqualTo("https://example.com/" + code);
        }

        assertThat(stats.getEntityUpdateCount()).isZero();
        assertThat(stats.getEntityInsertCount()).isZero();
        assertThat(stats.getEntityDeleteCount()).isZero();
        // At most 1 SELECT per redirect (cache miss when Redis is offline); never an extra UPDATE query
        assertThat(stats.getQueryExecutionCount()).isLessThanOrEqualTo(10L);

        assertThat(shortUrlRepository.findByShortCode(code).orElseThrow().getClickCount()).isEqualTo(0L);
        assertThat(shortUrlService.getClickCount(code, testUser)).isEqualTo(10L);

        int flushed = shortUrlService.getClickCounter().flushClickCounts();
        assertThat(flushed).isGreaterThanOrEqualTo(1);
        assertThat(shortUrlRepository.findByShortCode(code).orElseThrow().getClickCount()).isEqualTo(10L);
    }

    @Test
    @DisplayName("Multi-wave and multi-code batch flush persists exact deltas without double-counting")
    void flushClickCounts_MultipleWavesAndMultiCodeBatch_NoDoubleCounting() throws Exception {
        String codeA = createPersistedShortUrl("waveA").getShortCode();
        String codeB = createPersistedShortUrl("waveB").getShortCode();

        // Wave 1: 20 concurrent redirects on codeA, 7 sequential on codeB
        ExecutorService executor = Executors.newFixedThreadPool(10);
        List<Callable<String>> wave1Tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            wave1Tasks.add(() -> shortUrlService.getOriginalUrl(codeA));
        }
        for (Future<String> f : executor.invokeAll(wave1Tasks)) {
            assertThat(f.get()).isEqualTo("https://example.com/" + codeA);
        }
        for (int i = 0; i < 7; i++) {
            assertThat(shortUrlService.getOriginalUrl(codeB)).isEqualTo("https://example.com/" + codeB);
        }

        assertThat(shortUrlService.getClickCounter().flushClickCounts()).isGreaterThanOrEqualTo(2);
        assertThat(shortUrlRepository.findByShortCode(codeA).orElseThrow().getClickCount()).isEqualTo(20L);
        assertThat(shortUrlRepository.findByShortCode(codeB).orElseThrow().getClickCount()).isEqualTo(7L);

        // Wave 2: 15 more concurrent redirects on codeA only
        List<Callable<String>> wave2Tasks = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            wave2Tasks.add(() -> shortUrlService.getOriginalUrl(codeA));
        }
        for (Future<String> f : executor.invokeAll(wave2Tasks)) {
            assertThat(f.get()).isEqualTo("https://example.com/" + codeA);
        }
        executor.shutdown();

        assertThat(shortUrlService.getClickCounter().flushClickCounts()).isGreaterThanOrEqualTo(1);
        assertThat(shortUrlRepository.findByShortCode(codeA).orElseThrow().getClickCount()).isEqualTo(35L);
        assertThat(shortUrlRepository.findByShortCode(codeB).orElseThrow().getClickCount()).isEqualTo(7L);

        // Wave 3: zero new clicks -> no-op flush
        assertThat(shortUrlService.getClickCounter().flushClickCounts()).isEqualTo(0);
        assertThat(shortUrlRepository.findByShortCode(codeA).orElseThrow().getClickCount()).isEqualTo(35L);
        assertThat(shortUrlRepository.findByShortCode(codeB).orElseThrow().getClickCount()).isEqualTo(7L);
    }

    @Test
    @DisplayName("Batch containing a deleted short_code succeeds and updates remaining valid short codes")
    void flushClickCounts_WithDeletedShortCodeInBatch_PersistsValidEntriesCleanly() {
        ShortUrl validUrl = createPersistedShortUrl("valid");
        ShortUrl deletedUrl = createPersistedShortUrl("deleted");

        for (int i = 0; i < 3; i++) {
            shortUrlService.getOriginalUrl(validUrl.getShortCode());
        }
        for (int i = 0; i < 4; i++) {
            shortUrlService.getOriginalUrl(deletedUrl.getShortCode());
        }

        // Simulate row deletion directly in DB before flush runs
        shortUrlRepository.deleteById(deletedUrl.getId());

        int flushed = shortUrlService.getClickCounter().flushClickCounts();
        assertThat(flushed).isGreaterThanOrEqualTo(2);
        assertThat(shortUrlRepository.findByShortCode(validUrl.getShortCode()).orElseThrow().getClickCount()).isEqualTo(3L);
        assertThat(shortUrlRepository.findByShortCode(deletedUrl.getShortCode())).isEmpty();
    }

    @Test
    @DisplayName("@Async flushClickCountsAsync persists pending clicks via Spring async executor")
    void flushClickCountsAsync_PersistsPendingClicks() throws Exception {
        String code = createPersistedShortUrl("async").getShortCode();
        for (int i = 0; i < 6; i++) {
            shortUrlService.getOriginalUrl(code);
        }

        assertThat(shortUrlRepository.findByShortCode(code).orElseThrow().getClickCount()).isEqualTo(0L);

        CompletableFuture<Integer> future = shortUrlService.getClickCounter().flushClickCountsAsync();
        Integer flushed = future.get(5, TimeUnit.SECONDS);

        assertThat(flushed).isGreaterThanOrEqualTo(1);
        assertThat(shortUrlRepository.findByShortCode(code).orElseThrow().getClickCount()).isEqualTo(6L);
    }

    @Nested
    @NestedTestConfiguration(NestedTestConfiguration.EnclosingConfiguration.OVERRIDE)
    @SpringBootTest(properties = {
            "app.clicks.flush-initial-delay-ms=50",
            "app.clicks.flush-interval-ms=100",
            "spring.datasource.url=jdbc:h2:mem:sched_flush_db;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE"
    })
    @DirtiesContext
    class ScheduledAutoFlushTest {

        @Autowired
        private ShortUrlService scheduledShortUrlService;

        @Autowired
        private ShortUrlRepository scheduledShortUrlRepository;

        @Autowired
        private UserRepository scheduledUserRepository;

        @Test
        @DisplayName("@Scheduled flush automatically persists accumulated clicks to DB")
        void scheduledFlush_PersistsPendingClicksAutomatically() throws Exception {
            User owner = scheduledUserRepository.save(
                    new User("sched.flush." + System.nanoTime() + "@example.com", "hash", Role.CLIENT));
            Long seqId = scheduledShortUrlRepository.getNextSequenceValue();
            String code = "sched-" + seqId;
            scheduledShortUrlService.evictCache(code);
            scheduledShortUrlRepository.save(ShortUrl.builder()
                    .id(seqId)
                    .shortCode(code)
                    .originalUrl("https://example.com/" + code)
                    .user(owner)
                    .clickCount(0L)
                    .build());

            for (int i = 0; i < 5; i++) {
                scheduledShortUrlService.getOriginalUrl(code);
            }

            long deadline = System.currentTimeMillis() + 5000L;
            long persistedCount = 0L;
            while (System.currentTimeMillis() < deadline) {
                persistedCount = scheduledShortUrlRepository.findByShortCode(code)
                        .map(ShortUrl::getClickCount)
                        .orElse(0L);
                if (persistedCount == 5L) {
                    break;
                }
                Thread.sleep(50L);
            }

            assertThat(persistedCount).isEqualTo(5L);
        }
    }
}
