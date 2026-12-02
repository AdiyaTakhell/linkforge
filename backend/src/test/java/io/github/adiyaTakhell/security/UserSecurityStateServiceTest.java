package io.github.adiyaTakhell.security;

import io.github.adiyaTakhell.redis.RedisService;
import io.github.adiyaTakhell.user.Role;
import io.github.adiyaTakhell.user.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserSecurityStateServiceTest {

    @Mock
    private RedisService redisService;

    @Mock
    private UserRepository userRepository;

    @Test
    @DisplayName("Redis hit returns cached role without hitting PostgreSQL")
    void getActiveRole_RedisHit_DoesNotQueryDatabase() {
        UserSecurityStateService service = new UserSecurityStateService(
                redisService, userRepository, Clock.systemUTC(), 60_000L, 100);
        when(redisService.get("user:security:10")).thenReturn(Optional.of("ADMIN"));

        Role role = service.getActiveRole(10L, Role.CLIENT);

        assertThat(role).isEqualTo(Role.ADMIN);
        verifyNoInteractions(userRepository);
    }

    @Test
    @DisplayName("Redis miss queries PostgreSQL and re-warms Redis for active users")
    void getActiveRole_RedisMiss_QueriesDbAndRewarmsRedis() {
        UserSecurityStateService service = new UserSecurityStateService(
                redisService, userRepository, Clock.systemUTC(), 60_000L, 100);
        when(redisService.get("user:security:11")).thenReturn(Optional.empty());
        when(userRepository.findRoleById(11L)).thenReturn(Optional.of(Role.CLIENT));

        Role role = service.getActiveRole(11L, Role.ADMIN);

        assertThat(role).isEqualTo(Role.CLIENT);
        verify(redisService).set("user:security:11", "CLIENT", Duration.ofMillis(60_000L));
    }

    @Test
    @DisplayName("Redis miss for deleted user returns null and marks DELETED in Redis")
    void getActiveRole_RedisMissDeletedUser_RevokesImmediately() {
        UserSecurityStateService service = new UserSecurityStateService(
                redisService, userRepository, Clock.systemUTC(), 60_000L, 100);
        when(redisService.get("user:security:12")).thenReturn(Optional.empty());
        when(userRepository.findRoleById(12L)).thenReturn(Optional.empty());

        Role role = service.getActiveRole(12L, Role.ADMIN);

        assertThat(role).isNull();
        verify(redisService).set("user:security:12", "DELETED", Duration.ofMillis(60_000L));
    }

    @Test
    @DisplayName("Fails closed when both Redis and PostgreSQL fail and no valid local entry exists")
    void getActiveRole_RedisAndDbFailureWithoutLocalEntry_FailsClosed() {
        UserSecurityStateService service = new UserSecurityStateService(
                redisService, userRepository, Clock.systemUTC(), 60_000L, 100);
        when(redisService.get("user:security:13")).thenThrow(new RuntimeException("Redis down"));
        when(userRepository.findRoleById(13L)).thenThrow(new RuntimeException("DB down"));

        Role role = service.getActiveRole(13L, Role.ADMIN);

        assertThat(role).isNull();
    }

    @Test
    @DisplayName("Local cache enforces max capacity and TTL expiration")
    void localCache_EnforcesBoundedCapacityAndTtl() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-01T12:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };

        UserSecurityStateService service = new UserSecurityStateService(
                null, null, mutableClock, 5_000L, 2);

        service.cacheUserRole(1L, Role.CLIENT);
        service.cacheUserRole(2L, Role.CLIENT);
        service.cacheUserRole(3L, Role.ADMIN);

        assertThat(service.getLocalCacheSize()).isEqualTo(2);
        // Key 1 was evicted by LRU; falls back to fallbackRole since DB is null
        assertThat(service.getActiveRole(3L, Role.CLIENT)).isEqualTo(Role.ADMIN);

        // Advance past TTL -> local cache entry expires
        now.set(now.get().plusSeconds(10));
        assertThat(service.getActiveRole(3L, Role.CLIENT)).isEqualTo(Role.CLIENT);
        assertThat(service.getLocalCacheSize()).isEqualTo(1);
    }

    @Test
    @DisplayName("Defers Redis/local writes until transaction commit and skips on rollback")
    void markUserDeleted_WaitsForTransactionCommit() {
        UserSecurityStateService service = new UserSecurityStateService(
                redisService, userRepository, Clock.systemUTC(), 60_000L, 100);

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service.markUserDeleted(99L);

            verify(redisService, never()).set("user:security:99", "DELETED", Duration.ofMillis(60_000L));
            assertThat(service.getLocalCacheSize()).isZero();

            // Simulate rollback: afterCompletion(STATUS_ROLLED_BACK) must not write Redis
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            verify(redisService, never()).set("user:security:99", "DELETED", Duration.ofMillis(60_000L));

            // Simulate commit: afterCommit must write Redis
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            verify(redisService).set("user:security:99", "DELETED", Duration.ofMillis(60_000L));
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
