package io.github.adiyaTakhell.security;

import io.github.adiyaTakhell.redis.RedisService;
import io.github.adiyaTakhell.user.Role;
import io.github.adiyaTakhell.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Service managing user security state (active role and revocation status) in Redis
 * with bounded, TTL-expiring local fallback, PostgreSQL authority on cache miss/outage,
 * and post-commit synchronization so rolled-back DB transactions never poison security state.
 */
@Service
public class UserSecurityStateService {

    private static final Logger logger = LoggerFactory.getLogger(UserSecurityStateService.class);
    private static final String REDIS_SECURITY_PREFIX = "user:security:";
    private static final String STATUS_DELETED = "DELETED";
    private static final int DEFAULT_MAX_LOCAL_CACHE_ENTRIES = 10_000;

    private record LocalCacheEntry(String state, long expiresAtMillis) {
        boolean isExpired(long nowMillis) {
            return nowMillis >= expiresAtMillis;
        }
    }

    private final RedisService redisService;
    private final UserRepository userRepository;
    private final Clock clock;
    private final Duration cacheTtl;
    private final int maxLocalCacheEntries;
    private final Map<Long, LocalCacheEntry> localCache;

    public UserSecurityStateService(
            @Autowired(required = false) RedisService redisService,
            @Value("${jwt.expiration-ms:86400000}") long jwtExpirationMs
    ) {
        this(redisService, null, Clock.systemUTC(), jwtExpirationMs, DEFAULT_MAX_LOCAL_CACHE_ENTRIES);
    }

    @Autowired
    public UserSecurityStateService(
            @Autowired(required = false) RedisService redisService,
            @Autowired(required = false) UserRepository userRepository,
            @Autowired(required = false) Clock clock,
            @Value("${jwt.expiration-ms:86400000}") long jwtExpirationMs,
            @Value("${app.security.local-cache-max-entries:10000}") int maxLocalCacheEntries
    ) {
        this.redisService = redisService;
        this.userRepository = userRepository;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.cacheTtl = Duration.ofMillis(Math.max(1L, jwtExpirationMs));
        this.maxLocalCacheEntries = Math.max(1, maxLocalCacheEntries);
        final int capacityLimit = this.maxLocalCacheEntries;
        this.localCache = Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, LocalCacheEntry> eldest) {
                return size() > capacityLimit;
            }
        });
    }

    /**
     * Caches the active role of a user upon login or registration (deferred until DB commit if inside a transaction).
     */
    public void cacheUserRole(Long userId, Role role) {
        if (userId == null || role == null) {
            return;
        }
        runAfterCommit(() -> writeSecurityState(userId, role.name()));
    }

    /**
     * Updates the role of a user when an admin changes their role (deferred until DB commit if inside a transaction).
     */
    public void updateUserRole(Long userId, Role newRole) {
        if (userId == null || newRole == null) {
            return;
        }
        cacheUserRole(userId, newRole);
    }

    /**
     * Marks a user as deleted, immediately revoking all existing tokens once the DB transaction commits.
     */
    public void markUserDeleted(Long userId) {
        if (userId == null) {
            return;
        }
        runAfterCommit(() -> writeSecurityState(userId, STATUS_DELETED));
    }

    /**
     * Retrieves the active role for the given user:
     * 1. Reads from Redis (fast path, zero DB queries on hit).
     * 2. On Redis miss or outage, checks PostgreSQL (authoritative source) and re-warms Redis when healthy.
     * 3. Falls back to bounded local cache if DB is unavailable (or null/not configured in unit tests).
     * Returns {@code null} if the user has been deleted or cannot be verified when DB lookup fails.
     */
    public Role getActiveRole(Long userId, Role fallbackRole) {
        if (userId == null) {
            return null;
        }
        String key = REDIS_SECURITY_PREFIX + userId;
        boolean redisAvailable = false;

        // 1. Try reading from Redis
        if (redisService != null) {
            try {
                Optional<String> cached = redisService.get(key);
                redisAvailable = true;
                if (cached.isPresent()) {
                    String state = cached.get();
                    if (STATUS_DELETED.equals(state)) {
                        logger.debug("User {} found marked DELETED in Redis", userId);
                        putLocal(userId, STATUS_DELETED);
                        return null;
                    }
                    try {
                        Role role = Role.valueOf(state);
                        putLocal(userId, role.name());
                        return role;
                    } catch (IllegalArgumentException e) {
                        logger.warn("Invalid role in Redis cache for user {}: {}", userId, state);
                    }
                }
            } catch (Exception ex) {
                logger.debug("Redis read failed for user security state {}: {}", userId, ex.getMessage());
            }
        }

        // 2. On Redis miss or outage, consult PostgreSQL as source of truth
        boolean dbQueriedAndFailed = false;
        if (userRepository != null) {
            try {
                Optional<Role> dbRole = userRepository.findRoleById(userId);
                if (dbRole.isEmpty()) {
                    logger.debug("User {} not found in database; treating token as revoked", userId);
                    putLocal(userId, STATUS_DELETED);
                    if (redisService != null && redisAvailable) {
                        writeRedisQuietly(key, STATUS_DELETED);
                    }
                    return null;
                }
                Role activeRole = dbRole.get();
                putLocal(userId, activeRole.name());
                if (redisService != null && redisAvailable) {
                    writeRedisQuietly(key, activeRole.name());
                }
                return activeRole;
            } catch (Exception ex) {
                dbQueriedAndFailed = true;
                logger.warn("Database fallback failed for user security state {}: {}", userId, ex.getMessage());
            }
        }

        // 3. Fall back to bounded, TTL-checked local in-memory cache
        String localState = getLocal(userId);
        if (localState != null) {
            if (STATUS_DELETED.equals(localState)) {
                return null;
            }
            try {
                return Role.valueOf(localState);
            } catch (IllegalArgumentException ignored) {
            }
        }

        // 4. Fail closed if DB verification was configured and failed; only trust fallbackRole in DB-less unit mode
        return dbQueriedAndFailed ? null : fallbackRole;
    }

    public void clearLocalCache() {
        localCache.clear();
    }

    int getLocalCacheSize() {
        return localCache.size();
    }

    private void writeSecurityState(Long userId, String state) {
        putLocal(userId, state);
        if (redisService != null) {
            writeRedisQuietly(REDIS_SECURITY_PREFIX + userId, state);
        }
    }

    private void writeRedisQuietly(String key, String value) {
        try {
            redisService.set(key, value, cacheTtl);
            logger.debug("Cached security state for key {} as {} in Redis", key, value);
        } catch (Exception ex) {
            logger.warn("Failed to set user security state in Redis for key {}: {}", key, ex.getMessage());
        }
    }

    private void putLocal(Long userId, String state) {
        long expiresAt = clock.millis() + cacheTtl.toMillis();
        localCache.put(userId, new LocalCacheEntry(state, expiresAt));
    }

    private String getLocal(Long userId) {
        synchronized (localCache) {
            LocalCacheEntry entry = localCache.get(userId);
            if (entry == null) {
                return null;
            }
            if (entry.isExpired(clock.millis())) {
                localCache.remove(userId);
                return null;
            }
            return entry.state();
        }
    }

    private static void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
