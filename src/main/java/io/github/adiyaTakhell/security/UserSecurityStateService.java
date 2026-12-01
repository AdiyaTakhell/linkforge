package io.github.adiyaTakhell.security;

import io.github.adiyaTakhell.redis.RedisService;
import io.github.adiyaTakhell.user.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Service managing user security state (active role and revocation status) in Redis
 * with sub-millisecond lookups, eliminating stale JWT role trust without querying PostgreSQL.
 */
@Service
public class UserSecurityStateService {

    private static final Logger logger = LoggerFactory.getLogger(UserSecurityStateService.class);
    private static final String REDIS_SECURITY_PREFIX = "user:security:";
    private static final String STATUS_DELETED = "DELETED";

    private final RedisService redisService;
    private final Duration cacheTtl;
    private final Map<Long, String> localCache = new ConcurrentHashMap<>();

    public UserSecurityStateService(
            @Autowired(required = false) RedisService redisService,
            @Value("${jwt.expiration-ms:86400000}") long jwtExpirationMs
    ) {
        this.redisService = redisService;
        this.cacheTtl = Duration.ofMillis(jwtExpirationMs);
    }

    /**
     * Caches the active role of a user upon login or registration.
     */
    public void cacheUserRole(Long userId, Role role) {
        if (userId == null || role == null) {
            return;
        }
        String key = REDIS_SECURITY_PREFIX + userId;
        String val = role.name();
        localCache.put(userId, val);
        if (redisService != null) {
            try {
                redisService.set(key, val, cacheTtl);
                logger.debug("Cached security state for user {} as {} in Redis", userId, val);
            } catch (Exception ex) {
                logger.warn("Failed to set user security state in Redis for user {}: {}", userId, ex.getMessage());
            }
        }
    }

    /**
     * Updates the role of a user when an admin changes their role.
     */
    public void updateUserRole(Long userId, Role newRole) {
        if (userId == null || newRole == null) {
            return;
        }
        cacheUserRole(userId, newRole);
    }

    /**
     * Marks a user as deleted, immediately revoking all existing tokens for this user.
     */
    public void markUserDeleted(Long userId) {
        if (userId == null) {
            return;
        }
        String key = REDIS_SECURITY_PREFIX + userId;
        localCache.put(userId, STATUS_DELETED);
        if (redisService != null) {
            try {
                redisService.set(key, STATUS_DELETED, cacheTtl);
                logger.debug("Marked user {} as DELETED in Redis", userId);
            } catch (Exception ex) {
                logger.warn("Failed to mark user deleted in Redis for user {}: {}", userId, ex.getMessage());
            }
        }
    }

    /**
     * Retrieves the active role for the given user, checking Redis and falling back safely.
     * Returns null if the user has been deleted or deactivated.
     */
    public Role getActiveRole(Long userId, Role fallbackRole) {
        if (userId == null) {
            return null;
        }
        String key = REDIS_SECURITY_PREFIX + userId;

        // 1. Try reading from Redis
        if (redisService != null) {
            try {
                Optional<String> cached = redisService.get(key);
                if (cached.isPresent()) {
                    String state = cached.get();
                    if (STATUS_DELETED.equals(state)) {
                        logger.debug("User {} found marked DELETED in Redis", userId);
                        return null;
                    }
                    try {
                        return Role.valueOf(state);
                    } catch (IllegalArgumentException e) {
                        logger.warn("Invalid role in Redis cache for user {}: {}", userId, state);
                    }
                }
            } catch (Exception ex) {
                logger.debug("Redis read failed for user security state {}: {}", userId, ex.getMessage());
            }
        }

        // 2. Fall back to local in-memory cache
        String localState = localCache.get(userId);
        if (localState != null) {
            if (STATUS_DELETED.equals(localState)) {
                return null;
            }
            try {
                return Role.valueOf(localState);
            } catch (IllegalArgumentException ignored) {
            }
        }

        // 3. Fall back to the token's claimed role if no explicit revocation/change was recorded
        return fallbackRole;
    }

    public void clearLocalCache() {
        localCache.clear();
    }
}
