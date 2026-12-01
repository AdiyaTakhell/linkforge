package io.github.adiyaTakhell.url;

import io.github.adiyaTakhell.redis.RedisService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Thread-safe atomic counter for URL clicks backed by Redis with periodic
 * asynchronous batch write-behind to PostgreSQL and non-blocking in-memory fallback.
 */
@Component
public class AtomicClickCounter {

    private static final Logger logger = LoggerFactory.getLogger(AtomicClickCounter.class);
    private static final String REDIS_COUNTER_PREFIX = "counter:clicks:";
    private static final String REDIS_PENDING_PREFIX = "counter:clicks:pending:";
    private static final String REDIS_DIRTY_SET_KEY = "counter:clicks:dirty";
    private static final int DEFAULT_MAX_IN_MEMORY_ENTRIES = 10_000;
    private static final int DEFAULT_FLUSH_BATCH_SIZE = 100;
    private static final int DEFAULT_MAX_FLUSH_BATCHES_PER_RUN = 1_000;
    private static final String BATCH_UPDATE_SQL =
            "UPDATE short_links SET click_count = click_count + ? WHERE short_code = ?";

    private final ShortUrlRepository shortUrlRepository;
    private final RedisService redisService;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final int maxInMemoryEntries;
    private final int flushBatchSize;
    private final int maxFlushBatchesPerRun;
    private final ConcurrentHashMap<String, AtomicLong> inMemoryCounters = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicLong> pendingInMemoryDeltas = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicLong> inFlightInMemoryDeltas = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicLong> pendingRedisLiveReconcile = new ConcurrentHashMap<>();
    private final ReentrantLock flushLock = new ReentrantLock();
    private final Object coldSeedLock = new Object();

    private void ensureCapacity() {
        if (inMemoryCounters.size() > maxInMemoryEntries) {
            var iterator = inMemoryCounters.keySet().iterator();
            int evicted = 0;
            int evictTarget = Math.max(1, maxInMemoryEntries / 10);
            while (iterator.hasNext() && evicted < evictTarget) {
                iterator.next();
                iterator.remove();
                evicted++;
            }
        }
    }

    @Autowired
    public AtomicClickCounter(
            ShortUrlRepository shortUrlRepository,
            @Autowired(required = false) RedisService redisService,
            @Autowired(required = false) JdbcTemplate jdbcTemplate,
            @Autowired(required = false) TransactionTemplate transactionTemplate,
            @Value("${app.clicks.max-in-memory-entries:10000}") int maxInMemoryEntries,
            @Value("${app.clicks.flush-batch-size:100}") int flushBatchSize,
            @Value("${app.clicks.max-flush-batches-per-run:1000}") int maxFlushBatchesPerRun) {
        this.shortUrlRepository = shortUrlRepository;
        this.redisService = redisService;
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = transactionTemplate;
        this.maxInMemoryEntries = Math.max(1, maxInMemoryEntries);
        this.flushBatchSize = Math.max(1, flushBatchSize);
        this.maxFlushBatchesPerRun = Math.max(1, maxFlushBatchesPerRun);
    }

    public AtomicClickCounter(
            ShortUrlRepository shortUrlRepository,
            RedisService redisService,
            JdbcTemplate jdbcTemplate,
            TransactionTemplate transactionTemplate) {
        this(shortUrlRepository, redisService, jdbcTemplate, transactionTemplate,
                DEFAULT_MAX_IN_MEMORY_ENTRIES, DEFAULT_FLUSH_BATCH_SIZE, DEFAULT_MAX_FLUSH_BATCHES_PER_RUN);
    }

    public AtomicClickCounter(
            ShortUrlRepository shortUrlRepository,
            RedisService redisService,
            JdbcTemplate jdbcTemplate) {
        this(shortUrlRepository, redisService, jdbcTemplate, null);
    }

    public AtomicClickCounter(ShortUrlRepository shortUrlRepository, RedisService redisService) {
        this(shortUrlRepository, redisService, null, null);
    }

    public AtomicClickCounter(ShortUrlRepository shortUrlRepository) {
        this(shortUrlRepository, null, null, null);
    }

    /**
     * Atomically increments the click counter for the given short code in Redis
     * (with pending write-behind delta tracking) or non-blocking in-memory fallback.
     * Never writes synchronously to the database on the redirect path.
     *
     * @param shortCode the short code to increment
     * @return the new incremented click count
     */
    public long incrementAndGet(String shortCode) {
        return incrementAndGet(shortCode, null);
    }

    /**
     * Atomically increments the click counter for the given short code in Redis
     * (with pending write-behind delta tracking) or non-blocking in-memory fallback,
     * optionally reusing an already-fetched DB click count for cold-start seeding.
     *
     * @param shortCode         the short code to increment
     * @param knownDbClickCount optional DB click count already loaded by caller, or {@code null}
     * @return the new incremented click count
     */
    public long incrementAndGet(String shortCode, Long knownDbClickCount) {
        long newCount;
        String redisKey = REDIS_COUNTER_PREFIX + shortCode;
        String pendingKey = REDIS_PENDING_PREFIX + shortCode;

        if (redisService != null) {
            try {
                if (redisService.hasKey(redisKey)) {
                    newCount = redisService.incrementClickCounter(
                            redisKey, pendingKey, REDIS_DIRTY_SET_KEY, shortCode, null);
                } else {
                    synchronized (coldSeedLock) {
                        if (!redisService.hasKey(redisKey)) {
                            long currentDbVal = resolveDbClickCount(shortCode, knownDbClickCount);
                            long seed = currentDbVal
                                    + getMapValue(pendingInMemoryDeltas, shortCode)
                                    + getMapValue(inFlightInMemoryDeltas, shortCode);
                            newCount = redisService.incrementClickCounter(
                                    redisKey, pendingKey, REDIS_DIRTY_SET_KEY, shortCode, seed);
                            pendingRedisLiveReconcile.remove(shortCode);
                        } else {
                            newCount = redisService.incrementClickCounter(
                                    redisKey, pendingKey, REDIS_DIRTY_SET_KEY, shortCode, null);
                        }
                    }
                }

                AtomicLong memCounter = inMemoryCounters.get(shortCode);
                if (memCounter != null) {
                    memCounter.accumulateAndGet(newCount, Math::max);
                }
            } catch (Exception e) {
                logger.warn("Redis counter increment failed for '{}', falling back to in-memory: {}", shortCode, e.getMessage());
                newCount = incrementInMemory(shortCode, knownDbClickCount);
            }
        } else {
            newCount = incrementInMemory(shortCode, knownDbClickCount);
        }

        logger.debug("Click counter for '{}' atomically incremented to {}", shortCode, newCount);
        return newCount;
    }

    /**
     * Retrieves the current click count for the given short code from Redis, memory, or database.
     *
     * @param shortCode the short code
     * @return the current click count
     */
    public long getCount(String shortCode) {
        String redisKey = REDIS_COUNTER_PREFIX + shortCode;
        if (redisService != null) {
            try {
                if (redisService.hasKey(redisKey)) {
                    return redisService.getCounter(redisKey) + getMapValue(pendingRedisLiveReconcile, shortCode);
                }
            } catch (Exception e) {
                logger.warn("Redis getCount failed for '{}', falling back: {}", shortCode, e.getMessage());
            }
        }

        AtomicLong counter = inMemoryCounters.get(shortCode);
        if (counter != null) {
            return counter.get();
        }
        synchronized (coldSeedLock) {
            long dbCount = shortUrlRepository.findByShortCode(shortCode)
                    .map(ShortUrl::getClickCount)
                    .orElse(0L);
            return dbCount
                    + getMapValue(pendingInMemoryDeltas, shortCode)
                    + getMapValue(inFlightInMemoryDeltas, shortCode);
        }
    }

    /**
     * Returns the underlying thread-safe AtomicLong counter for the given short code.
     *
     * @param shortCode the short code
     * @return AtomicLong counter instance
     */
    public AtomicLong getAtomicCounter(String shortCode) {
        AtomicLong counter = inMemoryCounters.get(shortCode);
        if (counter != null) {
            return counter;
        }
        ensureCapacity();
        long current = getCount(shortCode);
        AtomicLong candidate = new AtomicLong(current);
        AtomicLong existing = inMemoryCounters.putIfAbsent(shortCode, candidate);
        return existing != null ? existing : candidate;
    }

    /**
     * Resets or seeds the atomic counter for testing or cache invalidation.
     *
     * @param shortCode the short code
     * @param value     the new counter value
     */
    public void setCounter(String shortCode, long value) {
        String redisKey = REDIS_COUNTER_PREFIX + shortCode;
        if (redisService != null) {
            try {
                redisService.setCounter(redisKey, value);
            } catch (Exception e) {
                logger.warn("Redis setCounter failed for '{}': {}", shortCode, e.getMessage());
            }
        }
        synchronized (coldSeedLock) {
            pendingRedisLiveReconcile.remove(shortCode);
            AtomicLong counter = inMemoryCounters.get(shortCode);
            if (counter != null) {
                counter.set(value);
            } else {
                ensureCapacity();
                inMemoryCounters.put(shortCode, new AtomicLong(value));
            }
        }
    }

    /**
     * Evicts the in-memory and Redis counter entries and pending flush deltas for the given short code.
     *
     * @param shortCode the short code
     */
    public void evict(String shortCode) {
        String redisKey = REDIS_COUNTER_PREFIX + shortCode;
        String pendingKey = REDIS_PENDING_PREFIX + shortCode;
        if (redisService != null) {
            try {
                redisService.delete(redisKey);
                redisService.delete(pendingKey);
                redisService.removeFromSet(REDIS_DIRTY_SET_KEY, shortCode);
            } catch (Exception e) {
                logger.warn("Redis evict failed for '{}': {}", shortCode, e.getMessage());
            }
        }
        synchronized (coldSeedLock) {
            inMemoryCounters.remove(shortCode);
            pendingInMemoryDeltas.remove(shortCode);
            inFlightInMemoryDeltas.remove(shortCode);
            pendingRedisLiveReconcile.remove(shortCode);
        }
    }

    @Scheduled(
            fixedDelayString = "${app.clicks.flush-interval-ms:10000}",
            initialDelayString = "${app.clicks.flush-initial-delay-ms:10000}"
    )
    public void scheduledFlush() {
        flushClickCounts();
    }

    @Async
    public CompletableFuture<Integer> flushClickCountsAsync() {
        return CompletableFuture.completedFuture(flushClickCounts());
    }

    @PreDestroy
    public void onShutdown() {
        try {
            flushClickCounts();
        } catch (Exception e) {
            logger.warn("Error flushing click counts during shutdown: {}", e.getMessage());
        }
    }

    /**
     * Drains accumulated pending click deltas from Redis and in-memory fallback and
     * persists them in batch to PostgreSQL. Re-queues deltas if the database write fails.
     *
     * @return the number of short codes flushed to the database
     */
    public int flushClickCounts() {
        flushLock.lock();
        try {
            if (jdbcTemplate == null) {
                if (!pendingInMemoryDeltas.isEmpty()) {
                    logger.warn("Skipping click flush because JdbcTemplate is not configured ({} pending in-memory entries)",
                            pendingInMemoryDeltas.size());
                }
                return 0;
            }

            Map<String, Long> deltasToFlush = new LinkedHashMap<>();

            if (redisService != null) {
                List<String> failedRedisCodes = new ArrayList<>();
                try {
                    List<String> dirtyCodes;
                    int batches = 0;
                    do {
                        dirtyCodes = redisService.popFromSet(REDIS_DIRTY_SET_KEY, flushBatchSize);
                        if (dirtyCodes == null || dirtyCodes.isEmpty()) {
                            break;
                        }
                        for (String shortCode : dirtyCodes) {
                            try {
                                long delta = redisService.getAndDeleteCounter(REDIS_PENDING_PREFIX + shortCode);
                                if (delta > 0) {
                                    deltasToFlush.merge(shortCode, delta, Long::sum);
                                }
                            } catch (Exception ex) {
                                logger.warn("Failed draining Redis pending clicks for '{}': {}", shortCode, ex.getMessage());
                                failedRedisCodes.add(shortCode);
                            }
                        }
                        batches++;
                    } while (dirtyCodes.size() >= flushBatchSize && batches < maxFlushBatchesPerRun);
                } catch (Exception e) {
                    logger.warn("Redis dirty-set drain failed during flush: {}", e.getMessage());
                } finally {
                    if (!failedRedisCodes.isEmpty()) {
                        for (int i = 0; i < failedRedisCodes.size(); i += flushBatchSize) {
                            List<String> chunk = failedRedisCodes.subList(
                                    i, Math.min(i + flushBatchSize, failedRedisCodes.size()));
                            try {
                                redisService.addToSet(REDIS_DIRTY_SET_KEY, chunk.toArray(String[]::new));
                            } catch (Exception ex) {
                                logger.warn("Failed re-queueing {} failed dirty code(s) to Redis: {}",
                                        chunk.size(), ex.getMessage());
                                break;
                            }
                        }
                    }
                }
            }

            Map<String, Long> drainedInMemory = new LinkedHashMap<>();
            Map<String, Long> reconcileCandidates = new LinkedHashMap<>();
            Set<String> removedFromReconcileBeforeDb = new HashSet<>();

            synchronized (coldSeedLock) {
                for (String shortCode : pendingInMemoryDeltas.keySet()) {
                    pendingInMemoryDeltas.computeIfPresent(shortCode, (k, v) -> {
                        long delta = v.getAndSet(0L);
                        if (delta > 0) {
                            deltasToFlush.merge(shortCode, delta, Long::sum);
                            drainedInMemory.merge(shortCode, delta, Long::sum);
                            addToMap(inFlightInMemoryDeltas, shortCode, delta);
                        }
                        return null;
                    });
                }

                if (redisService != null && !pendingRedisLiveReconcile.isEmpty()) {
                    for (String shortCode : pendingRedisLiveReconcile.keySet()) {
                        pendingRedisLiveReconcile.computeIfPresent(shortCode, (k, v) -> {
                            long liveDelta = v.getAndSet(0L);
                            if (liveDelta > 0) {
                                reconcileCandidates.merge(shortCode, liveDelta, Long::sum);
                            }
                            return null;
                        });
                    }
                }
            }

            if (redisService != null && !reconcileCandidates.isEmpty()) {
                Map<String, Long> failedReconciles = new LinkedHashMap<>();
                boolean redisFailed = false;
                for (Map.Entry<String, Long> entry : reconcileCandidates.entrySet()) {
                    String shortCode = entry.getKey();
                    long liveDelta = entry.getValue();
                    if (redisFailed) {
                        failedReconciles.put(shortCode, liveDelta);
                        continue;
                    }
                    try {
                        Long updated = redisService.incrementByIfPresent(REDIS_COUNTER_PREFIX + shortCode, liveDelta);
                        if (updated == null) {
                            removedFromReconcileBeforeDb.add(shortCode);
                        }
                    } catch (Exception ex) {
                        logger.warn("Failed reconciling live Redis counter for '{}': {}", shortCode, ex.getMessage());
                        failedReconciles.put(shortCode, liveDelta);
                        redisFailed = true;
                    }
                }
                if (!failedReconciles.isEmpty()) {
                    synchronized (coldSeedLock) {
                        for (Map.Entry<String, Long> entry : failedReconciles.entrySet()) {
                            addToMap(pendingRedisLiveReconcile, entry.getKey(), entry.getValue());
                        }
                    }
                }
            }

            if (deltasToFlush.isEmpty()) {
                return 0;
            }

            List<Map.Entry<String, Long>> entries = new ArrayList<>(deltasToFlush.entrySet());
            try {
                if (transactionTemplate != null) {
                    transactionTemplate.executeWithoutResult(status -> executeBatchUpdate(entries));
                } else {
                    executeBatchUpdate(entries);
                }
                synchronized (coldSeedLock) {
                    for (Map.Entry<String, Long> entry : drainedInMemory.entrySet()) {
                        addToMap(inFlightInMemoryDeltas, entry.getKey(), -entry.getValue());
                    }
                }
                logger.debug("Flushed pending click deltas for {} short URL(s)", entries.size());
                return entries.size();
            } catch (Exception e) {
                logger.error("Failed to batch flush {} click delta(s) to database; re-queueing: {}",
                        deltasToFlush.size(), e.getMessage(), e);
                requeueDeltas(deltasToFlush, drainedInMemory, removedFromReconcileBeforeDb);
                return 0;
            }
        } finally {
            flushLock.unlock();
        }
    }

    private void executeBatchUpdate(List<Map.Entry<String, Long>> entries) {
        int[][] updateCounts = jdbcTemplate.batchUpdate(
                BATCH_UPDATE_SQL,
                entries,
                flushBatchSize,
                (ps, entry) -> {
                    ps.setLong(1, entry.getValue());
                    ps.setString(2, entry.getKey());
                }
        );
        if (updateCounts == null) {
            return;
        }
        int index = 0;
        for (int[] batch : updateCounts) {
            if (batch == null) {
                continue;
            }
            for (int count : batch) {
                if (count == 0 && index < entries.size()) {
                    logger.debug("Skipped click flush for deleted or missing short code '{}'", entries.get(index).getKey());
                }
                index++;
            }
        }
    }

    private void requeueDeltas(
            Map<String, Long> deltasToFlush,
            Map<String, Long> drainedInMemory,
            Set<String> removedFromReconcileBeforeDb) {
        Map<String, Long> memoryFallbackDeltas = new LinkedHashMap<>();
        for (Map.Entry<String, Long> entry : deltasToFlush.entrySet()) {
            String shortCode = entry.getKey();
            long delta = entry.getValue();
            if (delta <= 0) {
                continue;
            }
            boolean requeuedToRedis = false;
            if (redisService != null) {
                try {
                    redisService.incrementBy(REDIS_PENDING_PREFIX + shortCode, delta);
                    redisService.addToSet(REDIS_DIRTY_SET_KEY, shortCode);
                    requeuedToRedis = true;
                } catch (Exception ex) {
                    logger.warn("Failed re-queueing pending clicks to Redis for '{}', falling back to memory: {}",
                            shortCode, ex.getMessage());
                }
            }
            if (!requeuedToRedis) {
                memoryFallbackDeltas.put(shortCode, delta);
            }
        }

        synchronized (coldSeedLock) {
            for (Map.Entry<String, Long> entry : drainedInMemory.entrySet()) {
                addToMap(inFlightInMemoryDeltas, entry.getKey(), -entry.getValue());
            }
            for (Map.Entry<String, Long> entry : memoryFallbackDeltas.entrySet()) {
                String shortCode = entry.getKey();
                long delta = entry.getValue();
                recordInMemoryPendingDelta(shortCode, delta);
                if (removedFromReconcileBeforeDb.contains(shortCode)) {
                    long restoreReconcile = Math.min(delta, drainedInMemory.getOrDefault(shortCode, 0L));
                    addToMap(pendingRedisLiveReconcile, shortCode, restoreReconcile);
                }
            }
        }
    }

    private long incrementInMemory(String shortCode, Long knownDbClickCount) {
        synchronized (coldSeedLock) {
            AtomicLong counter = inMemoryCounters.get(shortCode);
            if (counter == null) {
                ensureCapacity();
                long currentDbVal = resolveDbClickCount(shortCode, knownDbClickCount);
                long seed = currentDbVal
                        + getMapValue(pendingInMemoryDeltas, shortCode)
                        + getMapValue(inFlightInMemoryDeltas, shortCode);
                AtomicLong candidate = new AtomicLong(seed);
                AtomicLong existing = inMemoryCounters.putIfAbsent(shortCode, candidate);
                counter = existing != null ? existing : candidate;
            }
            long newCount = counter.incrementAndGet();
            recordInMemoryPendingDelta(shortCode, 1L);
            addToMap(pendingRedisLiveReconcile, shortCode, 1L);
            return newCount;
        }
    }

    private long resolveDbClickCount(String shortCode, Long knownDbClickCount) {
        if (knownDbClickCount != null) {
            return knownDbClickCount;
        }
        return shortUrlRepository.findByShortCode(shortCode)
                .map(ShortUrl::getClickCount)
                .orElse(0L);
    }

    private void recordInMemoryPendingDelta(String shortCode, long delta) {
        addToMap(pendingInMemoryDeltas, shortCode, delta);
    }

    private static long getMapValue(ConcurrentHashMap<String, AtomicLong> map, String shortCode) {
        AtomicLong val = map.get(shortCode);
        return val != null ? val.get() : 0L;
    }

    private static void addToMap(ConcurrentHashMap<String, AtomicLong> map, String shortCode, long delta) {
        if (delta == 0) {
            return;
        }
        map.compute(shortCode, (k, v) -> {
            if (v == null) {
                return delta > 0 ? new AtomicLong(delta) : null;
            }
            long updated = v.addAndGet(delta);
            return updated > 0 ? v : null;
        });
    }
}
