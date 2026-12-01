package io.github.adiyaTakhell.url;

import io.github.adiyaTakhell.redis.RedisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ParameterizedPreparedStatementSetter;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AtomicClickCounterTest {

    private static final String BATCH_UPDATE_SQL =
            "UPDATE short_links SET click_count = click_count + ? WHERE short_code = ?";

    @Mock
    private ShortUrlRepository shortUrlRepository;

    @Mock
    private RedisService redisService;

    @Mock
    private JdbcTemplate jdbcTemplate;

    private AtomicClickCounter clickCounter;

    @BeforeEach
    void setUp() {
        clickCounter = new AtomicClickCounter(shortUrlRepository);
    }

    @Test
    @DisplayName("IncrementAndGet starts at initial count and increments atomically without DB write")
    void incrementAndGet_StartsAtInitialAndIncrements() {
        ShortUrl url = new ShortUrl(1L, "abc", "https://example.com", null, null, 5L);
        when(shortUrlRepository.findByShortCode("abc")).thenReturn(Optional.of(url));

        long count1 = clickCounter.incrementAndGet("abc");
        assertThat(count1).isEqualTo(6L);

        long count2 = clickCounter.incrementAndGet("abc");
        assertThat(count2).isEqualTo(7L);

        verify(shortUrlRepository, never()).incrementClickCount(anyString());
    }

    @Test
    @DisplayName("GetCount returns current in-memory or database count")
    void getCount_ReturnsCount() {
        ShortUrl url = new ShortUrl(1L, "code1", "https://example.com", null, null, 10L);
        when(shortUrlRepository.findByShortCode("code1")).thenReturn(Optional.of(url));

        assertThat(clickCounter.getCount("code1")).isEqualTo(10L);

        clickCounter.incrementAndGet("code1");
        assertThat(clickCounter.getCount("code1")).isEqualTo(11L);
    }

    @Test
    @DisplayName("GetAtomicCounter returns underlying AtomicLong")
    void getAtomicCounter_ReturnsAtomicLong() {
        ShortUrl url = new ShortUrl(1L, "code2", "https://example.com", null, null, 3L);
        when(shortUrlRepository.findByShortCode("code2")).thenReturn(Optional.of(url));

        AtomicLong atomic = clickCounter.getAtomicCounter("code2");
        assertThat(atomic.get()).isEqualTo(3L);

        clickCounter.incrementAndGet("code2");
        assertThat(atomic.get()).isEqualTo(4L);
    }

    @Test
    @DisplayName("SetCounter and Evict work as expected")
    void setCounterAndEvict() {
        clickCounter.setCounter("test", 99L);
        assertThat(clickCounter.getCount("test")).isEqualTo(99L);

        clickCounter.evict("test");
        when(shortUrlRepository.findByShortCode("test")).thenReturn(Optional.empty());
        assertThat(clickCounter.getCount("test")).isEqualTo(0L);
    }

    @Test
    @DisplayName("Concurrent increments via AtomicClickCounter are safe and flushed in one batch")
    @SuppressWarnings("unchecked")
    void concurrentIncrements_AreSafeAndAccurate() throws Exception {
        AtomicClickCounter batchCounter = new AtomicClickCounter(shortUrlRepository, null, jdbcTemplate);
        ShortUrl url = new ShortUrl(1L, "concurrent-code", "https://example.com", null, null, 0L);
        when(shortUrlRepository.findByShortCode("concurrent-code")).thenReturn(Optional.of(url));
        when(jdbcTemplate.batchUpdate(eq(BATCH_UPDATE_SQL), any(Collection.class), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(new int[][]{{1}});

        int threadCount = 30;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threadCount);

        for (int i = 0; i < threadCount; i++) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    batchCounter.incrementAndGet("concurrent-code");
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        doneLatch.await();
        executor.shutdown();

        assertThat(batchCounter.getCount("concurrent-code")).isEqualTo(30L);
        verify(shortUrlRepository, never()).incrementClickCount(anyString());

        int flushed = batchCounter.flushClickCounts();
        assertThat(flushed).isEqualTo(1);
        verify(jdbcTemplate, times(1)).batchUpdate(
                eq(BATCH_UPDATE_SQL),
                org.mockito.ArgumentMatchers.argThat((Collection<Map.Entry<String, Long>> entries) ->
                        entries.size() == 1
                                && entries.iterator().next().getKey().equals("concurrent-code")
                                && entries.iterator().next().getValue() == 30L),
                eq(100),
                any(ParameterizedPreparedStatementSetter.class));
    }

    @Test
    @DisplayName("With Redis, incrementAndGet atomically increments live, pending, and dirty set in one script without DB writes")
    void incrementAndGet_WithRedis_IncrementsTotalAndPendingAndDirtySet_NeverWritesDb() {
        AtomicClickCounter redisCounter = new AtomicClickCounter(shortUrlRepository, redisService, jdbcTemplate);
        when(redisService.hasKey("counter:clicks:abc")).thenReturn(true);
        when(redisService.incrementClickCounter(
                "counter:clicks:abc",
                "counter:clicks:pending:abc",
                "counter:clicks:dirty",
                "abc",
                null)).thenReturn(6L);

        long result = redisCounter.incrementAndGet("abc");

        assertThat(result).isEqualTo(6L);
        verify(redisService, times(1)).incrementClickCounter(
                "counter:clicks:abc",
                "counter:clicks:pending:abc",
                "counter:clicks:dirty",
                "abc",
                null);
        verify(shortUrlRepository, never()).incrementClickCount(anyString());
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    @DisplayName("When Redis throws exception, incrementAndGet falls back to non-blocking in-memory counter and pending delta")
    @SuppressWarnings("unchecked")
    void incrementAndGet_WhenRedisThrows_FallsBackToInMemoryAndPendingDelta() {
        AtomicClickCounter fallbackCounter = new AtomicClickCounter(shortUrlRepository, redisService, jdbcTemplate);
        ShortUrl url = new ShortUrl(1L, "resilient", "https://example.com", null, null, 2L);
        when(redisService.hasKey("counter:clicks:resilient")).thenThrow(new RuntimeException("Redis unavailable"));
        when(shortUrlRepository.findByShortCode("resilient")).thenReturn(Optional.of(url));
        when(jdbcTemplate.batchUpdate(eq(BATCH_UPDATE_SQL), any(Collection.class), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(new int[][]{{1}});

        long result = fallbackCounter.incrementAndGet("resilient");

        assertThat(result).isEqualTo(3L);
        verify(shortUrlRepository, never()).incrementClickCount(anyString());

        int flushed = fallbackCounter.flushClickCounts();
        assertThat(flushed).isEqualTo(1);
        verify(jdbcTemplate).batchUpdate(
                eq(BATCH_UPDATE_SQL),
                org.mockito.ArgumentMatchers.argThat((Collection<Map.Entry<String, Long>> entries) ->
                        entries.size() == 1
                                && entries.iterator().next().getKey().equals("resilient")
                                && entries.iterator().next().getValue() == 1L),
                eq(100),
                any(ParameterizedPreparedStatementSetter.class));
    }

    @Test
    @DisplayName("In-memory fallback queries DB only once on cold start")
    void incrementAndGet_InMemoryFallback_QueriesDbOnlyOnceOnColdStart() {
        ShortUrl url = new ShortUrl(1L, "cold", "https://example.com", null, null, 10L);
        when(shortUrlRepository.findByShortCode("cold")).thenReturn(Optional.of(url));

        for (int i = 0; i < 5; i++) {
            clickCounter.incrementAndGet("cold");
        }

        assertThat(clickCounter.getCount("cold")).isEqualTo(15L);
        verify(shortUrlRepository, times(1)).findByShortCode("cold");
        verify(shortUrlRepository, never()).incrementClickCount(anyString());
    }

    @Test
    @DisplayName("flushClickCounts drains both Redis and in-memory deltas into batch update")
    @SuppressWarnings("unchecked")
    void flushClickCounts_DrainsRedisAndInMemoryDeltas_ExecutesBatchUpdate() {
        AtomicClickCounter batchCounter = new AtomicClickCounter(shortUrlRepository, redisService, jdbcTemplate);

        // Simulate in-memory fallback increments on c2 (+2) and c3 (+4) when Redis throws
        when(redisService.hasKey("counter:clicks:c2")).thenThrow(new RuntimeException("Redis down"));
        when(redisService.hasKey("counter:clicks:c3")).thenThrow(new RuntimeException("Redis down"));
        when(shortUrlRepository.findByShortCode("c2")).thenReturn(Optional.empty());
        when(shortUrlRepository.findByShortCode("c3")).thenReturn(Optional.empty());

        batchCounter.incrementAndGet("c2");
        batchCounter.incrementAndGet("c2");
        batchCounter.incrementAndGet("c3");
        batchCounter.incrementAndGet("c3");
        batchCounter.incrementAndGet("c3");
        batchCounter.incrementAndGet("c3");

        // Now Redis is back for flush
        when(redisService.popFromSet("counter:clicks:dirty", 100))
                .thenReturn(List.of("c1", "c2"))
                .thenReturn(Collections.emptyList());
        when(redisService.getAndDeleteCounter("counter:clicks:pending:c1")).thenReturn(5L);
        when(redisService.getAndDeleteCounter("counter:clicks:pending:c2")).thenReturn(3L);
        when(jdbcTemplate.batchUpdate(eq(BATCH_UPDATE_SQL), any(Collection.class), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(new int[][]{{1, 1, 1}});

        int flushed = batchCounter.flushClickCounts();

        assertThat(flushed).isEqualTo(3);
        verify(jdbcTemplate, times(1)).batchUpdate(
                eq(BATCH_UPDATE_SQL),
                org.mockito.ArgumentMatchers.argThat((Collection<Map.Entry<String, Long>> entries) -> {
                    Map<String, Long> map = entries.stream()
                            .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
                    return map.size() == 3
                            && map.get("c1") == 5L
                            && map.get("c2") == 5L
                            && map.get("c3") == 4L;
                }),
                eq(100),
                any(ParameterizedPreparedStatementSetter.class));

        // Second flush is a no-op
        when(redisService.popFromSet("counter:clicks:dirty", 100)).thenReturn(Collections.emptyList());
        assertThat(batchCounter.flushClickCounts()).isEqualTo(0);
    }

    @Test
    @DisplayName("When DB batch fails, flushClickCounts re-queues Redis and in-memory deltas without data loss")
    @SuppressWarnings("unchecked")
    void flushClickCounts_WhenDbBatchFails_RequeuesRedisAndInMemoryDeltas() {
        AtomicClickCounter retryCounter = new AtomicClickCounter(shortUrlRepository, redisService, jdbcTemplate);

        when(redisService.popFromSet("counter:clicks:dirty", 100))
                .thenReturn(List.of("r1"))
                .thenReturn(List.of("r1"));
        when(redisService.getAndDeleteCounter("counter:clicks:pending:r1")).thenReturn(7L);

        when(jdbcTemplate.batchUpdate(eq(BATCH_UPDATE_SQL), any(Collection.class), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenThrow(new DataAccessResourceFailureException("DB down"))
                .thenReturn(new int[][]{{1}});

        int firstFlush = retryCounter.flushClickCounts();
        assertThat(firstFlush).isEqualTo(0);

        InOrder requeueOrder = inOrder(redisService);
        requeueOrder.verify(redisService).incrementBy("counter:clicks:pending:r1", 7L);
        requeueOrder.verify(redisService).addToSet("counter:clicks:dirty", "r1");

        int secondFlush = retryCounter.flushClickCounts();
        assertThat(secondFlush).isEqualTo(1);
    }

    @Test
    @DisplayName("When no pending deltas exist, flushClickCounts does not execute DB batch")
    void flushClickCounts_WhenNoPendingDeltas_DoesNotExecuteDbBatch() {
        AtomicClickCounter emptyCounter = new AtomicClickCounter(shortUrlRepository, null, jdbcTemplate);

        int flushed = emptyCounter.flushClickCounts();

        assertThat(flushed).isEqualTo(0);
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    @DisplayName("When JdbcTemplate is null, flushClickCounts returns 0 without draining in-memory deltas")
    void flushClickCounts_WhenJdbcTemplateNull_ReturnsZeroWithoutDraining() {
        when(shortUrlRepository.findByShortCode("keep-me")).thenReturn(Optional.empty());
        clickCounter.incrementAndGet("keep-me");

        int flushed = clickCounter.flushClickCounts();

        assertThat(flushed).isEqualTo(0);
        assertThat(clickCounter.getCount("keep-me")).isEqualTo(1L);
    }

    @Test
    @DisplayName("evict clears Redis live/pending keys, dirty set, and in-memory deltas")
    void evict_ClearsCountersAndPendingDeltas() {
        AtomicClickCounter evictCounter = new AtomicClickCounter(shortUrlRepository, redisService, jdbcTemplate);
        when(redisService.hasKey("counter:clicks:del1")).thenThrow(new RuntimeException("Redis down"));
        when(shortUrlRepository.findByShortCode("del1")).thenReturn(Optional.empty());

        evictCounter.incrementAndGet("del1");
        evictCounter.evict("del1");

        verify(redisService).delete("counter:clicks:del1");
        verify(redisService).delete("counter:clicks:pending:del1");
        verify(redisService).removeFromSet("counter:clicks:dirty", "del1");

        when(redisService.popFromSet("counter:clicks:dirty", 100)).thenReturn(Collections.emptyList());
        assertThat(evictCounter.flushClickCounts()).isEqualTo(0);
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    @DisplayName("flushClickCounts does not livelock when >=100 dirty codes fail drain and re-queues after loop")
    void flushClickCounts_When100OrMoreDirtyCodesFailDrain_DoesNotLivelockAndRequeuesAfterLoop() {
        AtomicClickCounter livelockCounter = new AtomicClickCounter(shortUrlRepository, redisService, jdbcTemplate);
        List<String> failingBatch = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            failingBatch.add("fail-" + i);
        }
        when(redisService.popFromSet("counter:clicks:dirty", 100))
                .thenReturn(failingBatch)
                .thenReturn(Collections.emptyList());
        when(redisService.getAndDeleteCounter(anyString()))
                .thenThrow(new RuntimeException("WRONGTYPE or Lua ACL failure"));

        int flushed = assertTimeoutPreemptively(Duration.ofSeconds(2), livelockCounter::flushClickCounts);

        assertThat(flushed).isZero();
        InOrder order = inOrder(redisService);
        order.verify(redisService, times(2)).popFromSet("counter:clicks:dirty", 100);
        order.verify(redisService).addToSet(eq("counter:clicks:dirty"), any(String[].class));
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    @DisplayName("flushClickCounts flushes healthy codes and defers re-queue of failing codes when batch is mixed")
    @SuppressWarnings("unchecked")
    void flushClickCounts_WhenMixedHealthyAnd100FailingDirtyCodes_FlushesHealthyAndRequeuesFailed() {
        AtomicClickCounter mixedCounter = new AtomicClickCounter(shortUrlRepository, redisService, jdbcTemplate);
        List<String> batch1 = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            batch1.add("bad-" + i);
        }
        when(redisService.popFromSet("counter:clicks:dirty", 100))
                .thenReturn(batch1)
                .thenReturn(List.of("good-1"))
                .thenReturn(Collections.emptyList());
        when(redisService.getAndDeleteCounter(anyString())).thenAnswer(invocation -> {
            String key = invocation.getArgument(0);
            if (key.endsWith("good-1")) {
                return 4L;
            }
            throw new RuntimeException("Drain failed for " + key);
        });
        when(jdbcTemplate.batchUpdate(eq(BATCH_UPDATE_SQL), any(Collection.class), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(new int[][]{{1}});

        int flushed = assertTimeoutPreemptively(Duration.ofSeconds(2), mixedCounter::flushClickCounts);

        assertThat(flushed).isEqualTo(1);
        InOrder order = inOrder(redisService);
        order.verify(redisService, times(2)).popFromSet("counter:clicks:dirty", 100);
        order.verify(redisService).addToSet(eq("counter:clicks:dirty"), any(String[].class));
        verify(jdbcTemplate, times(1)).batchUpdate(
                eq(BATCH_UPDATE_SQL),
                org.mockito.ArgumentMatchers.argThat((Collection<Map.Entry<String, Long>> entries) ->
                        entries.size() == 1
                                && entries.iterator().next().getKey().equals("good-1")
                                && entries.iterator().next().getValue() == 4L),
                eq(100),
                any(ParameterizedPreparedStatementSetter.class));
    }

    @Test
    @DisplayName("When atomic Redis increment throws, fallback to in-memory never double-counts")
    @SuppressWarnings("unchecked")
    void incrementAndGet_WhenAtomicRedisIncrementThrows_FallsBackWithoutDoubleCounting() {
        AtomicClickCounter atomicFallbackCounter = new AtomicClickCounter(shortUrlRepository, redisService, jdbcTemplate);
        ShortUrl url = new ShortUrl(1L, "partial1", "https://example.com", null, null, 0L);
        when(shortUrlRepository.findByShortCode("partial1")).thenReturn(Optional.of(url));

        when(redisService.hasKey("counter:clicks:partial1")).thenReturn(false, false, true);
        when(redisService.incrementClickCounter(
                eq("counter:clicks:partial1"),
                eq("counter:clicks:pending:partial1"),
                eq("counter:clicks:dirty"),
                eq("partial1"),
                eq(0L)))
                .thenReturn(1L);
        when(redisService.incrementClickCounter(
                eq("counter:clicks:partial1"),
                eq("counter:clicks:pending:partial1"),
                eq("counter:clicks:dirty"),
                eq("partial1"),
                isNull()))
                .thenThrow(new RuntimeException("Simulated transient Redis disconnect"));

        assertThat(atomicFallbackCounter.incrementAndGet("partial1")).isEqualTo(1L);
        assertThat(atomicFallbackCounter.incrementAndGet("partial1")).isEqualTo(1L);

        when(redisService.popFromSet("counter:clicks:dirty", 100))
                .thenReturn(List.of("partial1"))
                .thenReturn(Collections.emptyList());
        when(redisService.getAndDeleteCounter("counter:clicks:pending:partial1")).thenReturn(1L);
        when(jdbcTemplate.batchUpdate(eq(BATCH_UPDATE_SQL), any(Collection.class), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(new int[][]{{1}});

        int flushed = atomicFallbackCounter.flushClickCounts();

        assertThat(flushed).isEqualTo(1);
        verify(jdbcTemplate, times(1)).batchUpdate(
                eq(BATCH_UPDATE_SQL),
                org.mockito.ArgumentMatchers.argThat((Collection<Map.Entry<String, Long>> entries) ->
                        entries.size() == 1
                                && entries.iterator().next().getKey().equals("partial1")
                                && entries.iterator().next().getValue() == 2L),
                eq(100),
                any(ParameterizedPreparedStatementSetter.class));
    }

    @Test
    @DisplayName("After Redis outage recovery, flushClickCounts reconciles live Redis counter and getCount stays accurate")
    @SuppressWarnings("unchecked")
    void flushClickCounts_AfterRedisOutageRecovery_ReconcilesLiveRedisCounter() {
        AtomicClickCounter reconcileCounter = new AtomicClickCounter(shortUrlRepository, redisService, jdbcTemplate);
        ShortUrl url = new ShortUrl(1L, "drift", "https://example.com", null, null, 10L);
        when(shortUrlRepository.findByShortCode("drift")).thenReturn(Optional.of(url));

        // 3 clicks during Redis outage (DB already has 10)
        when(redisService.hasKey("counter:clicks:drift")).thenThrow(new RuntimeException("Redis down"));
        for (int i = 0; i < 3; i++) {
            reconcileCounter.incrementAndGet("drift");
        }

        // Flush while Redis is still down: DB gets +3, pendingRedisLiveReconcile retains +3
        when(redisService.popFromSet("counter:clicks:dirty", 100)).thenThrow(new RuntimeException("Redis down"));
        when(redisService.incrementByIfPresent("counter:clicks:drift", 3L)).thenThrow(new RuntimeException("Redis down"));
        when(jdbcTemplate.batchUpdate(eq(BATCH_UPDATE_SQL), any(Collection.class), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenReturn(new int[][]{{1}});
        assertThat(reconcileCounter.flushClickCounts()).isEqualTo(1);

        // Redis recovers with pre-outage live key = 10: getCount immediately includes unreconciled +3
        org.mockito.Mockito.reset(redisService);
        when(redisService.hasKey("counter:clicks:drift")).thenReturn(true);
        when(redisService.getCounter("counter:clicks:drift")).thenReturn(10L);
        assertThat(reconcileCounter.getCount("drift")).isEqualTo(13L);

        // Next flush reconciles live Redis counter via incrementByIfPresent(+3 -> 13)
        when(redisService.popFromSet("counter:clicks:dirty", 100)).thenReturn(Collections.emptyList());
        when(redisService.incrementByIfPresent("counter:clicks:drift", 3L)).thenReturn(13L);
        when(redisService.getCounter("counter:clicks:drift")).thenReturn(13L);

        assertThat(reconcileCounter.flushClickCounts()).isZero();
        verify(redisService).incrementByIfPresent("counter:clicks:drift", 3L);
        assertThat(reconcileCounter.getCount("drift")).isEqualTo(13L);
    }

    @Test
    @DisplayName("Cold Redis incrementAndGet concurrent with in-flight flush includes in-flight outage deltas in seed")
    @SuppressWarnings("unchecked")
    void incrementAndGet_ColdRedisConcurrentWithFlush_IncludesInFlightOutageDeltas() throws Exception {
        AtomicClickCounter raceCounter = new AtomicClickCounter(shortUrlRepository, redisService, jdbcTemplate);
        ShortUrl url = new ShortUrl(1L, "raceSeed", "https://example.com", null, null, 0L);
        when(shortUrlRepository.findByShortCode("raceSeed")).thenReturn(Optional.of(url));

        // 5 clicks during outage
        when(redisService.hasKey("counter:clicks:raceSeed")).thenThrow(new RuntimeException("Redis down"));
        for (int i = 0; i < 5; i++) {
            raceCounter.incrementAndGet("raceSeed");
        }

        // Recover Redis (empty key) and pause flush inside jdbcTemplate.batchUpdate
        org.mockito.Mockito.reset(redisService);
        when(redisService.popFromSet("counter:clicks:dirty", 100)).thenReturn(Collections.emptyList());
        when(redisService.incrementByIfPresent("counter:clicks:raceSeed", 5L)).thenReturn(null);
        when(redisService.hasKey("counter:clicks:raceSeed")).thenReturn(false);
        when(redisService.incrementClickCounter(
                eq("counter:clicks:raceSeed"),
                eq("counter:clicks:pending:raceSeed"),
                eq("counter:clicks:dirty"),
                eq("raceSeed"),
                anyLong()))
                .thenAnswer(invocation -> {
                    Long seed = invocation.getArgument(4);
                    return seed + 1L;
                });

        CountDownLatch batchEntered = new CountDownLatch(1);
        CountDownLatch releaseBatch = new CountDownLatch(1);
        when(jdbcTemplate.batchUpdate(eq(BATCH_UPDATE_SQL), any(Collection.class), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenAnswer(invocation -> {
                    batchEntered.countDown();
                    releaseBatch.await(5, TimeUnit.SECONDS);
                    return new int[][]{{1}};
                });

        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<Integer> flushFuture = executor.submit(raceCounter::flushClickCounts);
        assertThat(batchEntered.await(5, TimeUnit.SECONDS)).isTrue();

        long coldClickResult = raceCounter.incrementAndGet("raceSeed");

        releaseBatch.countDown();
        assertThat(flushFuture.get(5, TimeUnit.SECONDS)).isEqualTo(1);
        executor.shutdown();

        assertThat(coldClickResult).isEqualTo(6L);
        verify(redisService).incrementClickCounter(
                "counter:clicks:raceSeed",
                "counter:clicks:pending:raceSeed",
                "counter:clicks:dirty",
                "raceSeed",
                5L);
    }

    @Test
    @DisplayName("incrementAndGet with knownDbClickCount avoids redundant findByShortCode DB query")
    void incrementAndGet_WithKnownDbClickCount_AvoidsRedundantDbQuery() {
        long count1 = clickCounter.incrementAndGet("known", 7L);
        long count2 = clickCounter.incrementAndGet("known", 7L);

        assertThat(count1).isEqualTo(8L);
        assertThat(count2).isEqualTo(9L);
        verify(shortUrlRepository, never()).findByShortCode("known");
        verify(shortUrlRepository, never()).incrementClickCount(anyString());
    }

    @Test
    @DisplayName("Concurrent in-memory fallback increments with concurrent flushes reconcile exact total to Redis without double-counting")
    @SuppressWarnings("unchecked")
    void concurrentInMemoryIncrementsAndFlush_KeepReconcileConsistent() throws Exception {
        AtomicClickCounter concurrentCounter = new AtomicClickCounter(shortUrlRepository, redisService, jdbcTemplate);
        ShortUrl url = new ShortUrl(1L, "conc-reconcile", "https://example.com", null, null, 0L);
        when(shortUrlRepository.findByShortCode("conc-reconcile")).thenReturn(Optional.of(url));

        AtomicLong redisLive = new AtomicLong(0L);
        AtomicLong dbTotal = new AtomicLong(0L);
        when(redisService.hasKey("counter:clicks:conc-reconcile")).thenThrow(new RuntimeException("Redis outage"));
        when(redisService.popFromSet("counter:clicks:dirty", 100)).thenReturn(Collections.emptyList());
        when(redisService.incrementByIfPresent(eq("counter:clicks:conc-reconcile"), anyLong()))
                .thenAnswer(invocation -> {
                    long delta = invocation.getArgument(1);
                    return redisLive.addAndGet(delta);
                });
        when(jdbcTemplate.batchUpdate(eq(BATCH_UPDATE_SQL), any(Collection.class), anyInt(), any(ParameterizedPreparedStatementSetter.class)))
                .thenAnswer(invocation -> {
                    Collection<Map.Entry<String, Long>> entries = invocation.getArgument(1);
                    for (Map.Entry<String, Long> entry : entries) {
                        dbTotal.addAndGet(entry.getValue());
                    }
                    return new int[][]{{1}};
                });

        int writers = 8;
        int incrementsPerWriter = 25;
        ExecutorService executor = Executors.newFixedThreadPool(writers + 1);
        CountDownLatch startLatch = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();

        for (int w = 0; w < writers; w++) {
            futures.add(executor.submit(() -> {
                startLatch.await();
                for (int i = 0; i < incrementsPerWriter; i++) {
                    concurrentCounter.incrementAndGet("conc-reconcile");
                }
                return null;
            }));
        }
        futures.add(executor.submit(() -> {
            startLatch.await();
            for (int i = 0; i < 15; i++) {
                concurrentCounter.flushClickCounts();
            }
            return null;
        }));

        startLatch.countDown();
        for (Future<?> f : futures) {
            f.get(5, TimeUnit.SECONDS);
        }
        executor.shutdown();

        concurrentCounter.flushClickCounts();
        long expected = (long) writers * incrementsPerWriter;
        assertThat(dbTotal.get()).isEqualTo(expected);
        assertThat(redisLive.get()).isEqualTo(expected);
    }
}
