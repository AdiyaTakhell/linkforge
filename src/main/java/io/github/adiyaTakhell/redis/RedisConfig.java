package io.github.adiyaTakhell.redis;

import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.BatchStrategies;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;
import java.util.Map;

/**
 * Dedicated Redis and Caching configuration tuned for Upstash Redis (TLS via {@code rediss://},
 * TCP keep-alive against idle proxy disconnects, non-blocking SCAN cache clears, and fail-open
 * cache error handling so transient Redis outages fall back cleanly to Neon PostgreSQL).
 */
@Configuration
@EnableCaching
public class RedisConfig implements CachingConfigurer {

    private static final Logger logger = LoggerFactory.getLogger(RedisConfig.class);

    public static final String CACHE_URL_DETAILS = "urlDetails";
    private static final String CACHE_KEY_PREFIX = "linkforge:cache:";
    private static final long DEFAULT_CACHE_TTL_MS = 3_600_000L;
    private static final long DEFAULT_URL_DETAILS_CACHE_TTL_MS = 300_000L;
    private static final int DEFAULT_SCAN_BATCH_SIZE = 100;

    private final Duration cacheTtl;
    private final Duration urlDetailsCacheTtl;
    private final Duration connectTimeout;
    private final Duration keepAliveIdle;
    private final Duration keepAliveInterval;
    private final int keepAliveCount;

    public RedisConfig() {
        this(DEFAULT_CACHE_TTL_MS, DEFAULT_URL_DETAILS_CACHE_TTL_MS, 3000L, 15L, 5L, 3);
    }

    public RedisConfig(long cacheTtlMs) {
        this(cacheTtlMs, DEFAULT_URL_DETAILS_CACHE_TTL_MS, 3000L, 15L, 5L, 3);
    }

    @Autowired
    public RedisConfig(
            @Value("${spring.cache.redis.time-to-live:3600000}") long cacheTtlMs,
            @Value("${app.cache.url-details-ttl-ms:300000}") long urlDetailsCacheTtlMs,
            @Value("${app.redis.connect-timeout-ms:3000}") long connectTimeoutMs,
            @Value("${app.redis.keepalive-idle-seconds:15}") long keepAliveIdleSeconds,
            @Value("${app.redis.keepalive-interval-seconds:5}") long keepAliveIntervalSeconds,
            @Value("${app.redis.keepalive-count:3}") int keepAliveCount) {
        this.cacheTtl = cacheTtlMs > 0 ? Duration.ofMillis(cacheTtlMs) : Duration.ofMillis(DEFAULT_CACHE_TTL_MS);
        this.urlDetailsCacheTtl = urlDetailsCacheTtlMs > 0
                ? Duration.ofMillis(urlDetailsCacheTtlMs)
                : Duration.ofMillis(DEFAULT_URL_DETAILS_CACHE_TTL_MS);
        this.connectTimeout = Duration.ofMillis(Math.max(500L, connectTimeoutMs));
        this.keepAliveIdle = Duration.ofSeconds(Math.max(1L, keepAliveIdleSeconds));
        this.keepAliveInterval = Duration.ofSeconds(Math.max(1L, keepAliveIntervalSeconds));
        this.keepAliveCount = Math.max(1, keepAliveCount);
    }

    /**
     * Hardens Lettuce sockets for Upstash TLS endpoints by enabling TCP keep-alive probes,
     * command timeouts, and automatic reconnection when idle proxy connections are dropped.
     */
    @Bean
    public LettuceClientOptionsBuilderCustomizer upstashLettuceClientOptionsCustomizer() {
        return builder -> {
            SocketOptions.KeepAliveOptions keepAliveOptions = SocketOptions.KeepAliveOptions.builder()
                    .enable()
                    .idle(keepAliveIdle)
                    .interval(keepAliveInterval)
                    .count(keepAliveCount)
                    .build();

            SocketOptions socketOptions = SocketOptions.builder()
                    .connectTimeout(connectTimeout)
                    .keepAlive(keepAliveOptions)
                    .tcpNoDelay(true)
                    .build();

            builder.socketOptions(socketOptions)
                    .timeoutOptions(TimeoutOptions.enabled())
                    .autoReconnect(true);
        };
    }

    @Bean
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory connectionFactory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);

        StringRedisSerializer stringSerializer = new StringRedisSerializer();
        RedisSerializer<Object> jsonSerializer = RedisSerializer.json();

        template.setKeySerializer(stringSerializer);
        template.setHashKeySerializer(stringSerializer);
        template.setValueSerializer(jsonSerializer);
        template.setHashValueSerializer(jsonSerializer);
        template.afterPropertiesSet();
        return template;
    }

    @Bean
    public StringRedisTemplate stringRedisTemplate(RedisConnectionFactory connectionFactory) {
        return new StringRedisTemplate(connectionFactory);
    }

    @Bean
    @ConditionalOnMissingBean(CacheManager.class)
    public RedisCacheManager cacheManager(RedisConnectionFactory connectionFactory) {
        RedisCacheConfiguration defaultConfig = baseCacheConfiguration(cacheTtl);
        Map<String, RedisCacheConfiguration> cacheConfigurations = Map.of(
                CACHE_URL_DETAILS, baseCacheConfiguration(urlDetailsCacheTtl)
        );

        // Use SCAN instead of KEYS during cache clear operations for Upstash/serverless Redis compatibility.
        RedisCacheWriter cacheWriter = RedisCacheWriter.nonLockingRedisCacheWriter(
                connectionFactory,
                BatchStrategies.scan(DEFAULT_SCAN_BATCH_SIZE)
        );

        return RedisCacheManager.builder(cacheWriter)
                .cacheDefaults(defaultConfig)
                .withInitialCacheConfigurations(cacheConfigurations)
                .build();
    }

    @Override
    public CacheErrorHandler errorHandler() {
        return new CacheErrorHandler() {
            @Override
            public void handleCacheGetError(RuntimeException exception, Cache cache, Object key) {
                logger.warn("Redis cache GET failed for cache '{}' key '{}'; falling back to database: {}",
                        cacheName(cache), key, exception.getMessage());
            }

            @Override
            public void handleCachePutError(RuntimeException exception, Cache cache, Object key, Object value) {
                logger.warn("Redis cache PUT failed for cache '{}' key '{}': {}",
                        cacheName(cache), key, exception.getMessage());
            }

            @Override
            public void handleCacheEvictError(RuntimeException exception, Cache cache, Object key) {
                logger.warn("Redis cache EVICT failed for cache '{}' key '{}': {}",
                        cacheName(cache), key, exception.getMessage());
            }

            @Override
            public void handleCacheClearError(RuntimeException exception, Cache cache) {
                logger.warn("Redis cache CLEAR failed for cache '{}': {}",
                        cacheName(cache), exception.getMessage());
            }

            private String cacheName(Cache cache) {
                return cache != null ? cache.getName() : "unknown";
            }
        };
    }

    private static RedisCacheConfiguration baseCacheConfiguration(Duration ttl) {
        return RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(ttl)
                .disableCachingNullValues()
                .prefixCacheNameWith(CACHE_KEY_PREFIX)
                .serializeKeysWith(RedisSerializationContext.SerializationPair.fromSerializer(new StringRedisSerializer()))
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(RedisSerializer.json()));
    }
}

