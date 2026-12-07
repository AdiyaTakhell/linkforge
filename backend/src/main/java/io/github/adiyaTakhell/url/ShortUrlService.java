package io.github.adiyaTakhell.url;

import io.github.adiyaTakhell.observability.LinkforgeMetrics;
import io.github.adiyaTakhell.redis.RedisService;
import io.github.adiyaTakhell.url.dto.CreateShortUrlRequest;
import io.github.adiyaTakhell.url.dto.ShortUrlResponse;
import io.github.adiyaTakhell.url.exception.ResourceNotFoundException;
import io.github.adiyaTakhell.url.exception.ShortCodeConflictException;
import io.github.adiyaTakhell.url.exception.UrlExpiredException;
import io.github.adiyaTakhell.user.Role;
import io.github.adiyaTakhell.user.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

@Service
public class ShortUrlService {

    private static final Logger logger = LoggerFactory.getLogger(ShortUrlService.class);
    private static final String REDIS_URL_TARGET_PREFIX = "url:target:";
    private static final String REDIS_URL_NEGATIVE_PREFIX = "url:negative:";
    private static final String NEGATIVE_NOT_FOUND = "NOT_FOUND";
    private static final String NEGATIVE_EXPIRED = "EXPIRED";
    private static final Duration DEFAULT_CACHE_TTL = Duration.ofHours(24);
    private static final Duration DEFAULT_NEGATIVE_CACHE_TTL = Duration.ofSeconds(60);
    private static final Set<String> RESERVED_SHORT_CODES = Set.of(
            "api",
            "auth",
            "login",
            "register",
            "logout",
            "dashboard",
            "admin",
            "client",
            "public",
            "urls",
            "actuator",
            "health",
            "info",
            "metrics",
            "swagger-ui",
            "v3",
            "error",
            "favicon",
            "robots",
            "assets"
    );

    private final ShortUrlRepository shortUrlRepository;
    private final Clock clock;
    private final ShortCodeGenerator shortCodeGenerator;
    private final ExpirationPolicy expirationPolicy;
    private final AtomicClickCounter clickCounter;
    private final RedisService redisService;
    private final TransactionTemplate readOnlyTransactionTemplate;
    private final TransactionTemplate writeTransactionTemplate;
    private final Duration defaultCacheTtl;
    private final Duration negativeCacheTtl;
    private final LinkforgeMetrics linkforgeMetrics;

    @Autowired
    public ShortUrlService(
            ShortUrlRepository shortUrlRepository,
            Clock clock,
            ShortCodeGenerator shortCodeGenerator,
            ExpirationPolicy expirationPolicy,
            AtomicClickCounter clickCounter,
            @Autowired(required = false) RedisService redisService,
            @Autowired(required = false) PlatformTransactionManager transactionManager,
            @Value("${app.url.cache-ttl-ms:86400000}") long defaultCacheTtlMs,
            @Value("${app.url.negative-cache-ttl-ms:60000}") long negativeCacheTtlMs,
            @Autowired(required = false) LinkforgeMetrics linkforgeMetrics
    ) {
        this.shortUrlRepository = shortUrlRepository;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.shortCodeGenerator = shortCodeGenerator != null ? shortCodeGenerator : new RandomShortCodeGenerator();
        this.expirationPolicy = expirationPolicy != null ? expirationPolicy : new DefaultExpirationPolicy();
        this.clickCounter = clickCounter != null ? clickCounter : new AtomicClickCounter(shortUrlRepository, redisService);
        this.redisService = redisService;
        this.defaultCacheTtl = defaultCacheTtlMs > 0 ? Duration.ofMillis(defaultCacheTtlMs) : DEFAULT_CACHE_TTL;
        this.negativeCacheTtl = negativeCacheTtlMs > 0 ? Duration.ofMillis(negativeCacheTtlMs) : Duration.ZERO;
        this.linkforgeMetrics = linkforgeMetrics;
        if (transactionManager != null) {
            TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
            readOnly.setReadOnly(true);
            this.readOnlyTransactionTemplate = readOnly;
            this.writeTransactionTemplate = new TransactionTemplate(transactionManager);
        } else {
            this.readOnlyTransactionTemplate = null;
            this.writeTransactionTemplate = null;
        }
    }

    public ShortUrlService(
            ShortUrlRepository shortUrlRepository,
            Clock clock,
            ShortCodeGenerator shortCodeGenerator,
            ExpirationPolicy expirationPolicy,
            AtomicClickCounter clickCounter,
            RedisService redisService,
            PlatformTransactionManager transactionManager,
            long defaultCacheTtlMs,
            LinkforgeMetrics linkforgeMetrics
    ) {
        this(shortUrlRepository, clock, shortCodeGenerator, expirationPolicy, clickCounter, redisService,
                transactionManager, defaultCacheTtlMs, DEFAULT_NEGATIVE_CACHE_TTL.toMillis(), linkforgeMetrics);
    }

    public ShortUrlService(
            ShortUrlRepository shortUrlRepository,
            Clock clock,
            ShortCodeGenerator shortCodeGenerator,
            ExpirationPolicy expirationPolicy,
            AtomicClickCounter clickCounter,
            RedisService redisService,
            PlatformTransactionManager transactionManager,
            long defaultCacheTtlMs
    ) {
        this(shortUrlRepository, clock, shortCodeGenerator, expirationPolicy, clickCounter, redisService, transactionManager, defaultCacheTtlMs, null);
    }

    public ShortUrlService(
            ShortUrlRepository shortUrlRepository,
            Clock clock,
            ShortCodeGenerator shortCodeGenerator,
            ExpirationPolicy expirationPolicy,
            AtomicClickCounter clickCounter,
            RedisService redisService,
            PlatformTransactionManager transactionManager
    ) {
        this(shortUrlRepository, clock, shortCodeGenerator, expirationPolicy, clickCounter, redisService, transactionManager, DEFAULT_CACHE_TTL.toMillis());
    }

    public ShortUrlService(
            ShortUrlRepository shortUrlRepository,
            Clock clock,
            ShortCodeGenerator shortCodeGenerator,
            ExpirationPolicy expirationPolicy,
            AtomicClickCounter clickCounter,
            RedisService redisService
    ) {
        this(shortUrlRepository, clock, shortCodeGenerator, expirationPolicy, clickCounter, redisService, null);
    }

    public ShortUrlService(ShortUrlRepository shortUrlRepository, Clock clock) {
        this(shortUrlRepository, clock, new RandomShortCodeGenerator(), new DefaultExpirationPolicy(), null, null, null);
    }

    public ShortUrlResponse createShortUrl(CreateShortUrlRequest request) {
        return createShortUrl(request, null);
    }

    public ShortUrlResponse createShortUrl(CreateShortUrlRequest request, User user) {
        logger.info("Creating short URL for: {}", request.originalUrl());

        if (user == null && request.customCode() != null && !request.customCode().isBlank()) {
            logger.warn("Rejecting short URL creation: custom code '{}' is not allowed for anonymous users", request.customCode());
            throw new IllegalArgumentException("Custom code is not allowed for anonymous users");
        }

        boolean isCustom = request.customCode() != null && !request.customCode().isBlank();
        String customCode = isCustom ? request.customCode().trim() : null;

        if (isCustom && isReservedShortCode(customCode)) {
            logger.warn("Rejecting short URL creation: custom code '{}' is reserved", customCode);
            throw new IllegalArgumentException("Short code '" + customCode + "' is reserved and cannot be used");
        }

        // Fast-path pre-check for custom short code
        if (isCustom && shortUrlRepository.existsByShortCode(customCode)) {
            logger.warn("Custom short code '{}' is already in use", customCode);
            throw new ShortCodeConflictException("Short code '" + customCode + "' is already in use");
        }

        int maxAttempts = isCustom ? 1 : 5;
        ShortUrl saved = null;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            String shortCode;
            if (isCustom) {
                shortCode = customCode;
            } else {
                shortCode = shortCodeGenerator.generate();
                if (isReservedShortCode(shortCode) || shortUrlRepository.existsByShortCode(shortCode)) {
                    logger.warn("Generated short code '{}' collided or is reserved on attempt {}, regenerating", shortCode, attempt);
                    if (attempt == maxAttempts) {
                        throw new ShortCodeConflictException("Unable to allocate unique short code after " + maxAttempts + " attempts");
                    }
                    continue;
                }
            }

            final String finalShortCode = shortCode;
            try {
                saved = executeWrite(() -> {
                    Long id = shortUrlRepository.getNextSequenceValue();
                    Instant createdAt = Instant.now(clock);
                    Instant expiresAt = expirationPolicy.resolveExpiration(createdAt, request.expiresAt(), user == null);

                    ShortUrl shortUrl = ShortUrl.builder()
                            .id(id)
                            .shortCode(finalShortCode)
                            .originalUrl(request.originalUrl().trim())
                            .user(user)
                            .expiresAt(expiresAt)
                            .createdAt(createdAt)
                            .clickCount(0L)
                            .build();
                    return shortUrlRepository.save(shortUrl);
                });
                break;
            } catch (DataIntegrityViolationException ex) {
                if (isCustom) {
                    logger.warn("Database unique constraint conflict during concurrent creation of custom short code '{}': {}", customCode, ex.getMessage());
                    throw new ShortCodeConflictException("Short code '" + customCode + "' is already in use", ex);
                }
                logger.warn("Database unique constraint collision for generated short code '{}' on attempt {}, retrying...", shortCode, attempt);
                if (attempt == maxAttempts) {
                    throw new ShortCodeConflictException("Unable to allocate unique short code after " + maxAttempts + " attempts", ex);
                }
            }
        }

        // Pre-warm Redis cache with URL and expiration TTL outside DB transaction
        assert saved != null;
        evictNegativeCache(saved.getShortCode());
        cacheUrl(saved);

        if (linkforgeMetrics != null) {
            linkforgeMetrics.recordUrlCreated(isCustom, user != null);
        }

        logger.info("Successfully created short code '{}' (id: {}) for URL '{}', expiresAt: {}",
                saved.getShortCode(), saved.getId(), saved.getOriginalUrl(), saved.getExpiresAt());
        return ShortUrlResponse.from(saved);
    }

    public String getOriginalUrl(String shortCode) {
        logger.debug("Resolving original URL for short code: {}", shortCode);

        // Keep Redis lookups outside any DB transaction.
        String cacheKey = REDIS_URL_TARGET_PREFIX + shortCode;
        if (redisService != null) {
            try {
                Optional<String> cachedTarget = redisService.get(cacheKey);
                if (cachedTarget.isPresent()) {
                    clickCounter.incrementAndGet(shortCode);
                    if (linkforgeMetrics != null) {
                        linkforgeMetrics.recordUrlRedirect("hit");
                    }
                    return cachedTarget.get();
                }
                if (!negativeCacheTtl.isZero()) {
                    Optional<String> negativeState = redisService.get(REDIS_URL_NEGATIVE_PREFIX + shortCode);
                    if (negativeState.isPresent()) {
                        String state = negativeState.get();
                        if (NEGATIVE_EXPIRED.equals(state)) {
                            if (linkforgeMetrics != null) {
                                linkforgeMetrics.recordUrlRedirect("expired");
                            }
                            throw new UrlExpiredException("Short URL '" + shortCode + "' has expired");
                        }
                        if (NEGATIVE_NOT_FOUND.equals(state)) {
                            if (linkforgeMetrics != null) {
                                linkforgeMetrics.recordUrlRedirect("not_found");
                            }
                            throw new ResourceNotFoundException("Short URL not found for code: " + shortCode);
                        }
                    }
                }
            } catch (UrlExpiredException | ResourceNotFoundException ex) {
                throw ex;
            } catch (Exception e) {
                logger.warn("Redis cache read failed for short code '{}': {}", shortCode, e.getMessage());
            }
        }

        // Release the DB connection immediately after reading before caching in Redis.
        ShortUrl shortUrl;
        try {
            shortUrl = executeReadOnly(() -> findByCode(shortCode));
        } catch (ResourceNotFoundException ex) {
            cacheNegativeState(shortCode, NEGATIVE_NOT_FOUND);
            if (linkforgeMetrics != null) {
                linkforgeMetrics.recordUrlRedirect("not_found");
            }
            throw ex;
        }

        if (shortUrl.isExpired(Instant.now(clock))) {
            logger.warn("Short URL '{}' expired at {}", shortCode, shortUrl.getExpiresAt());
            cacheNegativeState(shortCode, NEGATIVE_EXPIRED);
            if (linkforgeMetrics != null) {
                linkforgeMetrics.recordUrlRedirect("expired");
            }
            throw new UrlExpiredException("Short URL '" + shortCode + "' has expired");
        }

        clickCounter.incrementAndGet(shortCode, shortUrl.getClickCount());

        cacheUrl(shortUrl);

        if (linkforgeMetrics != null) {
            linkforgeMetrics.recordUrlRedirect("miss");
        }

        return shortUrl.getOriginalUrl();
    }

    @Transactional(readOnly = true)
    public ShortUrlResponse getShortUrlDetails(String shortCode, User currentUser) {
        logger.debug("Fetching details for short code: {}", shortCode);
        ShortUrl shortUrl = findByCode(shortCode);
        validateAccess(shortUrl, currentUser);
        return toResponse(shortUrl);
    }

    public long getClickCount(String shortCode) {
        logger.debug("Fetching click count for short code: {}", shortCode);
        executeReadOnly(() -> {
            ShortUrl shortUrl = findByCode(shortCode);
            if (shortUrl.getUser() != null) {
                logger.warn("Access denied: short code '{}' is private and belongs to a user", shortCode);
                throw new AccessDeniedException("Access is denied");
            }
            return null;
        });
        return clickCounter.getCount(shortCode);
    }

    public long getClickCount(String shortCode, User currentUser) {
        logger.debug("Fetching click count for short code: {} by user: {}", shortCode, currentUser != null ? currentUser.getEmail() : "null");
        executeReadOnly(() -> {
            ShortUrl shortUrl = findByCode(shortCode);
            validateAccess(shortUrl, currentUser);
            return null;
        });
        return clickCounter.getCount(shortCode);
    }

    public AtomicClickCounter getClickCounter() {
        return clickCounter;
    }

    public void evictCache(String shortCode) {
        if (redisService != null) {
            try {
                redisService.delete(REDIS_URL_TARGET_PREFIX + shortCode);
                redisService.delete(REDIS_URL_NEGATIVE_PREFIX + shortCode);
            } catch (Exception e) {
                logger.warn("Redis evict cache failed for '{}': {}", shortCode, e.getMessage());
            }
        }
        clickCounter.evict(shortCode);
    }

    private void cacheNegativeState(String shortCode, String state) {
        if (redisService == null || negativeCacheTtl.isZero() || negativeCacheTtl.toMillis() <= 0) {
            return;
        }
        try {
            redisService.set(REDIS_URL_NEGATIVE_PREFIX + shortCode, state, negativeCacheTtl);
        } catch (Exception e) {
            logger.warn("Failed to negative-cache '{}' in Redis: {}", shortCode, e.getMessage());
        }
    }

    private void evictNegativeCache(String shortCode) {
        if (redisService == null) {
            return;
        }
        try {
            redisService.delete(REDIS_URL_NEGATIVE_PREFIX + shortCode);
        } catch (Exception e) {
            logger.warn("Failed to evict negative cache for '{}': {}", shortCode, e.getMessage());
        }
    }

    private void cacheUrl(ShortUrl shortUrl) {
        if (redisService == null) {
            return;
        }
        try {
            String cacheKey = REDIS_URL_TARGET_PREFIX + shortUrl.getShortCode();
            Instant expiresAt = shortUrl.getExpiresAt();
            if (expiresAt != null) {
                Duration remainingTtl = Duration.between(Instant.now(clock), expiresAt);
                if (remainingTtl.toMillis() > 0) {
                    redisService.set(cacheKey, shortUrl.getOriginalUrl(), remainingTtl);
                    logger.debug("Cached short code '{}' in Redis with TTL {} ms", shortUrl.getShortCode(), remainingTtl.toMillis());
                }
            } else {
                redisService.set(cacheKey, shortUrl.getOriginalUrl(), defaultCacheTtl);
                logger.debug("Cached short code '{}' in Redis with default TTL", shortUrl.getShortCode());
            }
        } catch (Exception e) {
            logger.warn("Failed to cache short URL '{}' in Redis: {}", shortUrl.getShortCode(), e.getMessage());
        }
    }

    private void validateAccess(ShortUrl shortUrl, User currentUser) {
        if (currentUser == null) {
            logger.warn("Unauthenticated access attempt to short code '{}'", shortUrl.getShortCode());
            throw new AccessDeniedException("Access is denied");
        }

        if (currentUser.getRole() == Role.ADMIN) {
            return;
        }

        if (currentUser.getRole() == Role.CLIENT) {
            if (shortUrl.getUser() != null && Objects.equals(shortUrl.getUser().getId(), currentUser.getId())) {
                return;
            }
        }

        logger.warn("User {} denied access to short code '{}' (owner: {})",
                currentUser.getId(), shortUrl.getShortCode(),
                shortUrl.getUser() != null ? shortUrl.getUser().getId() : "null");
        throw new AccessDeniedException("Access is denied");
    }

    private static boolean isReservedShortCode(String shortCode) {
        return shortCode != null && RESERVED_SHORT_CODES.contains(shortCode.toLowerCase(Locale.ROOT));
    }

    private ShortUrl findByCode(String shortCode) {
        return shortUrlRepository.findByShortCode(shortCode)
                .orElseThrow(() -> new ResourceNotFoundException("Short URL not found for code: " + shortCode));
    }

    private ShortUrlResponse toResponse(ShortUrl shortUrl) {
        return ShortUrlResponse.from(shortUrl);
    }

    private <T> T executeReadOnly(Supplier<T> action) {
        if (readOnlyTransactionTemplate != null) {
            return readOnlyTransactionTemplate.execute(status -> action.get());
        }
        return action.get();
    }

    private <T> T executeWrite(Supplier<T> action) {
        if (writeTransactionTemplate != null) {
            return writeTransactionTemplate.execute(status -> action.get());
        }
        return action.get();
    }
}
