package io.github.adiyaTakhell.redis;

import io.lettuce.core.ClientOptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.cache.Cache;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RedisConfigTest {

    @Test
    @DisplayName("Lettuce customizer enables TCP keep-alive, command timeouts, and auto-reconnect for Upstash")
    void upstashLettuceClientOptionsCustomizer_ConfiguresKeepAliveAndTimeouts() {
        RedisConfig config = new RedisConfig(3_600_000L, 300_000L, 2_500L, 15L, 5L, 3);
        LettuceClientOptionsBuilderCustomizer customizer = config.upstashLettuceClientOptionsCustomizer();

        ClientOptions.Builder builder = ClientOptions.builder();
        customizer.customize(builder);
        ClientOptions options = builder.build();

        assertThat(options.isAutoReconnect()).isTrue();
        assertThat(options.getTimeoutOptions().isTimeoutCommands()).isTrue();
        assertThat(options.getSocketOptions().isKeepAlive()).isTrue();
        assertThat(options.getSocketOptions().getKeepAlive().getIdle()).isEqualTo(Duration.ofSeconds(15));
        assertThat(options.getSocketOptions().getKeepAlive().getInterval()).isEqualTo(Duration.ofSeconds(5));
        assertThat(options.getSocketOptions().getKeepAlive().getCount()).isEqualTo(3);
        assertThat(options.getSocketOptions().isTcpNoDelay()).isTrue();
        assertThat(options.getSocketOptions().getConnectTimeout()).isEqualTo(Duration.ofMillis(2_500));
    }

    @Test
    @DisplayName("CacheErrorHandler fails open without throwing on Redis cache errors")
    void errorHandler_FailsOpenWithoutThrowing() {
        RedisConfig config = new RedisConfig();
        CacheErrorHandler errorHandler = config.errorHandler();
        Cache cache = mock(Cache.class);
        when(cache.getName()).thenReturn(RedisConfig.CACHE_URL_DETAILS);
        RuntimeException failure = new RuntimeException("Upstash timeout");

        assertThatCode(() -> {
            errorHandler.handleCacheGetError(failure, cache, "k1");
            errorHandler.handleCachePutError(failure, cache, "k1", "v1");
            errorHandler.handleCacheEvictError(failure, cache, "k1");
            errorHandler.handleCacheClearError(failure, cache);
        }).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("RedisCacheManager configures prefixed cache names and per-cache TTLs")
    void cacheManager_ConfiguresPrefixAndInitialCaches() {
        RedisConfig config = new RedisConfig(3_600_000L, 120_000L, 3_000L, 15L, 5L, 3);
        RedisConnectionFactory connectionFactory = mock(RedisConnectionFactory.class);

        RedisCacheManager cacheManager = config.cacheManager(connectionFactory);
        cacheManager.afterPropertiesSet();
        assertThat(cacheManager.getCacheConfigurations()).containsKey(RedisConfig.CACHE_URL_DETAILS);

        RedisCacheConfiguration detailsConfig = cacheManager.getCacheConfigurations().get(RedisConfig.CACHE_URL_DETAILS);
        assertThat(detailsConfig.getKeyPrefixFor(RedisConfig.CACHE_URL_DETAILS))
                .isEqualTo("linkforge:cache:" + RedisConfig.CACHE_URL_DETAILS + "::");
    }
}
