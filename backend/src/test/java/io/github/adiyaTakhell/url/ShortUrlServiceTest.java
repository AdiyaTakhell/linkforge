package io.github.adiyaTakhell.url;

import io.github.adiyaTakhell.redis.RedisService;
import io.github.adiyaTakhell.url.dto.CreateShortUrlRequest;
import io.github.adiyaTakhell.url.dto.ShortUrlResponse;
import io.github.adiyaTakhell.url.exception.ResourceNotFoundException;
import io.github.adiyaTakhell.url.exception.ShortCodeConflictException;
import io.github.adiyaTakhell.url.exception.UrlExpiredException;
import io.github.adiyaTakhell.user.Role;
import io.github.adiyaTakhell.user.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ShortUrlServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-06-01T12:00:00Z");

    @Mock
    private ShortUrlRepository shortUrlRepository;

    private ShortUrlService shortUrlService;

    @BeforeEach
    void setUp() {
        Clock fixedClock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        shortUrlService = new ShortUrlService(shortUrlRepository, fixedClock);
    }

    @Test
    @DisplayName("Should create short url with generated short code when no custom code is provided")
    void createShortUrl_WithoutCustomCode_GeneratesBase62Code() {
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/long-page", null);

        when(shortUrlRepository.getNextSequenceValue()).thenReturn(100000L);
        when(shortUrlRepository.existsByShortCode(anyString())).thenReturn(false);
        when(shortUrlRepository.save(any(ShortUrl.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ShortUrlResponse response = shortUrlService.createShortUrl(request);

        assertThat(response).isNotNull();
        assertThat(response.originalUrl()).isEqualTo("https://example.com/long-page");
        assertThat(response.shortCode()).isNotNull().hasSize(7).matches("^[a-zA-Z0-9]{7}$");
        assertThat(response.createdAt()).isEqualTo(FIXED_NOW);
        assertThat(response.expiresAt()).isEqualTo(FIXED_NOW.plus(Duration.ofHours(24)));
        verify(shortUrlRepository).getNextSequenceValue();
        verify(shortUrlRepository).save(any(ShortUrl.class));
    }

    @Test
    @DisplayName("Should regenerate short code when collision occurs")
    void createShortUrl_CollisionOccurs_Regenerates() {
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/collision-test", null);

        when(shortUrlRepository.getNextSequenceValue()).thenReturn(1L);
        when(shortUrlRepository.existsByShortCode(anyString()))
                .thenReturn(true)
                .thenReturn(false);
        when(shortUrlRepository.save(any(ShortUrl.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ShortUrlResponse response = shortUrlService.createShortUrl(request);

        assertThat(response).isNotNull();
        assertThat(response.shortCode()).isNotNull().hasSize(7);
        verify(shortUrlRepository, org.mockito.Mockito.atLeast(2)).existsByShortCode(anyString());
    }

    @Test
    @DisplayName("Should create short url with custom code when available")
    void createShortUrl_WithCustomCode_Success() {
        User user = new User("user@example.com", "hash", Role.CLIENT);
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/docs", "my-docs");

        when(shortUrlRepository.getNextSequenceValue()).thenReturn(1L);
        when(shortUrlRepository.existsByShortCode("my-docs")).thenReturn(false);
        when(shortUrlRepository.save(any(ShortUrl.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ShortUrlResponse response = shortUrlService.createShortUrl(request, user);

        assertThat(response).isNotNull();
        assertThat(response.shortCode()).isEqualTo("my-docs");
        assertThat(response.originalUrl()).isEqualTo("https://example.com/docs");
        assertThat(response.expiresAt()).isNull();
        verify(shortUrlRepository).save(any(ShortUrl.class));
    }

    @Test
    @DisplayName("Should reject custom code for anonymous user")
    void createShortUrl_AnonymousWithCustomCode_ThrowsIllegalArgumentException() {
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/docs", "my-docs");

        assertThatThrownBy(() -> shortUrlService.createShortUrl(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Custom code is not allowed for anonymous users");

        verify(shortUrlRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should create short url with optional expiration timestamp")
    void createShortUrl_WithExpiration_Success() {
        Instant expiresAt = FIXED_NOW.plusSeconds(3600);
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/docs", null, expiresAt);

        when(shortUrlRepository.getNextSequenceValue()).thenReturn(2L);
        when(shortUrlRepository.existsByShortCode(anyString())).thenReturn(false);
        when(shortUrlRepository.save(any(ShortUrl.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ShortUrlResponse response = shortUrlService.createShortUrl(request);

        assertThat(response).isNotNull();
        assertThat(response.expiresAt()).isEqualTo(expiresAt);
        assertThat(response.expiresAt().isAfter(response.createdAt())).isTrue();
    }

    @Test
    @DisplayName("Should reject creation when expiresAt is before createdAt")
    void createShortUrl_ExpiresAtBeforeCreatedAt_ThrowsIllegalArgumentException() {
        Instant pastExpiresAt = FIXED_NOW.minusSeconds(1);
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/docs", null, pastExpiresAt);

        when(shortUrlRepository.getNextSequenceValue()).thenReturn(1L);
        when(shortUrlRepository.existsByShortCode(anyString())).thenReturn(false);

        assertThatThrownBy(() -> shortUrlService.createShortUrl(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Expiration date must be in the future");

        verify(shortUrlRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should reject creation when expiresAt is equal to createdAt")
    void createShortUrl_ExpiresAtEqualToCreatedAt_ThrowsIllegalArgumentException() {
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/docs", null, FIXED_NOW);

        when(shortUrlRepository.getNextSequenceValue()).thenReturn(1L);
        when(shortUrlRepository.existsByShortCode(anyString())).thenReturn(false);

        assertThatThrownBy(() -> shortUrlService.createShortUrl(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Expiration date must be in the future");

        verify(shortUrlRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should create anonymous short url with 24 hours validity when expiresAt is null")
    void createShortUrl_AnonymousUser_DefaultsTo24HoursExpiration() {
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/docs", null);

        when(shortUrlRepository.getNextSequenceValue()).thenReturn(1L);
        when(shortUrlRepository.existsByShortCode(anyString())).thenReturn(false);
        when(shortUrlRepository.save(any(ShortUrl.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ShortUrlResponse response = shortUrlService.createShortUrl(request);

        assertThat(response.expiresAt()).isEqualTo(FIXED_NOW.plus(Duration.ofHours(24)));
    }

    @Test
    @DisplayName("Should throw IllegalArgumentException when anonymous short url expiresAt exceeds 24 hours")
    void createShortUrl_AnonymousUser_Exceeds24Hours_ThrowsIllegalArgumentException() {
        Instant excessive = FIXED_NOW.plus(Duration.ofHours(25));
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/docs", null, excessive);

        when(shortUrlRepository.getNextSequenceValue()).thenReturn(1L);
        when(shortUrlRepository.existsByShortCode(anyString())).thenReturn(false);

        assertThatThrownBy(() -> shortUrlService.createShortUrl(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Anonymous short URLs cannot exceed 24 hours validity");

        verify(shortUrlRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should create authenticated short url with no expiration when expiresAt is null")
    void createShortUrl_AuthenticatedUser_NoExpiration_DoesNotExpire() {
        User user = new User("user@example.com", "hash", Role.CLIENT);
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/docs", null);

        when(shortUrlRepository.getNextSequenceValue()).thenReturn(1L);
        when(shortUrlRepository.existsByShortCode(anyString())).thenReturn(false);
        when(shortUrlRepository.save(any(ShortUrl.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ShortUrlResponse response = shortUrlService.createShortUrl(request, user);

        assertThat(response.expiresAt()).isNull();
    }

    @Test
    @DisplayName("Should allow authenticated short url expiration to exceed 24 hours")
    void createShortUrl_AuthenticatedUser_CanExceed24Hours() {
        User user = new User("user@example.com", "hash", Role.CLIENT);
        Instant longTerm = FIXED_NOW.plus(Duration.ofDays(30));
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/docs", null, longTerm);

        when(shortUrlRepository.getNextSequenceValue()).thenReturn(1L);
        when(shortUrlRepository.existsByShortCode(anyString())).thenReturn(false);
        when(shortUrlRepository.save(any(ShortUrl.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ShortUrlResponse response = shortUrlService.createShortUrl(request, user);

        assertThat(response.expiresAt()).isEqualTo(longTerm);
    }

    @Test
    @DisplayName("Should throw ShortCodeConflictException when custom code already exists")
    void createShortUrl_WithExistingCustomCode_ThrowsConflict() {
        User user = new User("user@example.com", "hash", Role.CLIENT);
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/docs", "existing");

        when(shortUrlRepository.existsByShortCode("existing")).thenReturn(true);

        assertThatThrownBy(() -> shortUrlService.createShortUrl(request, user))
                .isInstanceOf(ShortCodeConflictException.class)
                .hasMessageContaining("existing");

        verify(shortUrlRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should convert DataIntegrityViolationException on save into ShortCodeConflictException for concurrent custom code race")
    void createShortUrl_ConcurrentCustomCodeRace_ThrowsShortCodeConflictException() {
        User user = new User("user@example.com", "hash", Role.CLIENT);
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/docs", "race-code");

        when(shortUrlRepository.getNextSequenceValue()).thenReturn(1L);
        when(shortUrlRepository.existsByShortCode("race-code")).thenReturn(false);
        when(shortUrlRepository.save(any(ShortUrl.class)))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("Unique constraint violation uk_short_links_short_code"));

        assertThatThrownBy(() -> shortUrlService.createShortUrl(request, user))
                .isInstanceOf(ShortCodeConflictException.class)
                .hasMessage("Short code 'race-code' is already in use");

        verify(shortUrlRepository).save(any(ShortUrl.class));
    }

    @Test
    @DisplayName("Should return original URL when short code exists and has no expiration (expiresAt = null)")
    void getOriginalUrl_NoExpiration_Success() {
        ShortUrl shortUrl = new ShortUrl(1L, "abc1234", "https://example.com", null, null);
        when(shortUrlRepository.findByShortCode("abc1234")).thenReturn(Optional.of(shortUrl));

        String url = shortUrlService.getOriginalUrl("abc1234");

        assertThat(url).isEqualTo("https://example.com");
    }

    @Test
    @DisplayName("Should return original URL when short code has future expiration timestamp")
    void getOriginalUrl_FutureExpiration_Success() {
        Instant future = FIXED_NOW.plusSeconds(3600);
        ShortUrl shortUrl = new ShortUrl(1L, "abc1234", "https://example.com", null, future);
        when(shortUrlRepository.findByShortCode("abc1234")).thenReturn(Optional.of(shortUrl));

        String url = shortUrlService.getOriginalUrl("abc1234");

        assertThat(url).isEqualTo("https://example.com");
    }

    @Test
    @DisplayName("Should throw UrlExpiredException when expiration timestamp is in the past")
    void getOriginalUrl_PastExpiration_ThrowsUrlExpiredException() {
        Instant past = FIXED_NOW.minusSeconds(1);
        ShortUrl shortUrl = new ShortUrl(1L, "abc1234", "https://example.com", null, past);
        when(shortUrlRepository.findByShortCode("abc1234")).thenReturn(Optional.of(shortUrl));

        assertThatThrownBy(() -> shortUrlService.getOriginalUrl("abc1234"))
                .isInstanceOf(UrlExpiredException.class)
                .hasMessageContaining("expired");
    }

    @Test
    @DisplayName("Should throw UrlExpiredException at the exact expiration timestamp")
    void getOriginalUrl_ExactExpiration_ThrowsUrlExpiredException() {
        ShortUrl shortUrl = new ShortUrl(1L, "abc1234", "https://example.com", null, FIXED_NOW);
        when(shortUrlRepository.findByShortCode("abc1234")).thenReturn(Optional.of(shortUrl));

        assertThatThrownBy(() -> shortUrlService.getOriginalUrl("abc1234"))
                .isInstanceOf(UrlExpiredException.class)
                .hasMessageContaining("expired");
    }

    @Test
    @DisplayName("Should throw ResourceNotFoundException when short code does not exist")
    void getOriginalUrl_NotFound_ThrowsException() {
        when(shortUrlRepository.findByShortCode("unknown")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> shortUrlService.getOriginalUrl("unknown"))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("unknown");
    }

    @Test
    @DisplayName("Should return short URL details when owner CLIENT accesses own URL")
    void getShortUrlDetails_ClientAccessesOwnUrl_Success() {
        User owner = new User("owner@example.com", "hash", Role.CLIENT);
        owner.setId(10L);

        ShortUrl shortUrl = new ShortUrl(1L, "client-code", "https://example.com/client", owner, null);
        when(shortUrlRepository.findByShortCode("client-code")).thenReturn(Optional.of(shortUrl));

        ShortUrlResponse response = shortUrlService.getShortUrlDetails("client-code", owner);

        assertThat(response).isNotNull();
        assertThat(response.shortCode()).isEqualTo("client-code");
        assertThat(response.originalUrl()).isEqualTo("https://example.com/client");
    }

    @Test
    @DisplayName("Should throw AccessDeniedException when non-owner CLIENT accesses another CLIENT URL")
    void getShortUrlDetails_ClientAccessesOtherClientUrl_ThrowsAccessDenied() {
        User owner = new User("owner@example.com", "hash", Role.CLIENT);
        owner.setId(10L);

        User intruder = new User("intruder@example.com", "hash", Role.CLIENT);
        intruder.setId(20L);

        ShortUrl shortUrl = new ShortUrl(1L, "client-code", "https://example.com/client", owner, null);
        when(shortUrlRepository.findByShortCode("client-code")).thenReturn(Optional.of(shortUrl));

        assertThatThrownBy(() -> shortUrlService.getShortUrlDetails("client-code", intruder))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("Access is denied");
    }

    @Test
    @DisplayName("Should throw AccessDeniedException when CLIENT accesses legacy unowned URL")
    void getShortUrlDetails_ClientAccessesUnownedUrl_ThrowsAccessDenied() {
        User client = new User("client@example.com", "hash", Role.CLIENT);
        client.setId(10L);

        ShortUrl unownedUrl = new ShortUrl(1L, "legacy-code", "https://example.com/legacy", null, null);
        when(shortUrlRepository.findByShortCode("legacy-code")).thenReturn(Optional.of(unownedUrl));

        assertThatThrownBy(() -> shortUrlService.getShortUrlDetails("legacy-code", client))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("Access is denied");
    }

    @Test
    @DisplayName("Should return short URL details when ADMIN accesses any CLIENT URL")
    void getShortUrlDetails_AdminAccessesClientUrl_Success() {
        User client = new User("client@example.com", "hash", Role.CLIENT);
        client.setId(10L);

        User admin = new User("admin@example.com", "hash", Role.ADMIN);
        admin.setId(99L);

        ShortUrl shortUrl = new ShortUrl(1L, "client-code", "https://example.com/client", client, null);
        when(shortUrlRepository.findByShortCode("client-code")).thenReturn(Optional.of(shortUrl));

        ShortUrlResponse response = shortUrlService.getShortUrlDetails("client-code", admin);

        assertThat(response).isNotNull();
        assertThat(response.shortCode()).isEqualTo("client-code");
        assertThat(response.originalUrl()).isEqualTo("https://example.com/client");
    }

    @Test
    @DisplayName("Should return short URL details when ADMIN accesses legacy unowned URL")
    void getShortUrlDetails_AdminAccessesUnownedUrl_Success() {
        User admin = new User("admin@example.com", "hash", Role.ADMIN);
        admin.setId(99L);

        ShortUrl unownedUrl = new ShortUrl(1L, "unowned-code", "https://example.com/unowned", null, null);
        when(shortUrlRepository.findByShortCode("unowned-code")).thenReturn(Optional.of(unownedUrl));

        ShortUrlResponse response = shortUrlService.getShortUrlDetails("unowned-code", admin);

        assertThat(response).isNotNull();
        assertThat(response.shortCode()).isEqualTo("unowned-code");
        assertThat(response.originalUrl()).isEqualTo("https://example.com/unowned");
    }

    @Test
    @DisplayName("Should throw AccessDeniedException when unauthenticated (null currentUser) requests details")
    void getShortUrlDetails_NullUser_ThrowsAccessDenied() {
        ShortUrl shortUrl = new ShortUrl(1L, "any-code", "https://example.com", null, null);
        when(shortUrlRepository.findByShortCode("any-code")).thenReturn(Optional.of(shortUrl));

        assertThatThrownBy(() -> shortUrlService.getShortUrlDetails("any-code", null))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("Access is denied");
    }

    @Test
    @DisplayName("Should throw ResourceNotFoundException when shortCode does not exist for details lookup")
    void getShortUrlDetails_NonExistentCode_ThrowsResourceNotFound() {
        User admin = new User("admin@example.com", "hash", Role.ADMIN);
        when(shortUrlRepository.findByShortCode("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> shortUrlService.getShortUrlDetails("missing", admin))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("missing");
    }

    @Test
    @DisplayName("Should increment click counter without synchronous DB write when getOriginalUrl is called")
    void getOriginalUrl_IncrementsClickCount() {
        ShortUrl shortUrl = new ShortUrl(1L, "click-code", "https://example.com/dest", null, null, 3L);
        when(shortUrlRepository.findByShortCode("click-code")).thenReturn(Optional.of(shortUrl));

        String dest = shortUrlService.getOriginalUrl("click-code");
        assertThat(dest).isEqualTo("https://example.com/dest");
        verify(shortUrlRepository, never()).incrementClickCount(anyString());
        verify(shortUrlRepository, never()).save(any());
        assertThat(shortUrl.getClickCount()).isEqualTo(3L);
        assertThat(shortUrlService.getClickCount("click-code")).isEqualTo(4L);
    }

    @Test
    @DisplayName("Should increment click counter with zero DB queries on Redis cache hit")
    void getOriginalUrl_RedisCacheHit_IncrementsCounterWithZeroDbQueriesOrWrites() {
        RedisService mockRedis = mock(RedisService.class);
        AtomicClickCounter mockCounter = mock(AtomicClickCounter.class);
        ShortUrlService cachedService = new ShortUrlService(
                shortUrlRepository,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC),
                new RandomShortCodeGenerator(),
                new DefaultExpirationPolicy(),
                mockCounter,
                mockRedis
        );
        when(mockRedis.get("url:target:cached")).thenReturn(Optional.of("https://example.com/cached"));

        String dest = cachedService.getOriginalUrl("cached");

        assertThat(dest).isEqualTo("https://example.com/cached");
        verify(mockCounter).incrementAndGet("cached");
        verifyNoInteractions(shortUrlRepository);
    }

    @Test
    @DisplayName("Should delete cached target URL and evict click counter on evictCache")
    void evictCache_DeletesTargetAndEvictsClickCounter() {
        RedisService mockRedis = mock(RedisService.class);
        AtomicClickCounter mockCounter = mock(AtomicClickCounter.class);
        ShortUrlService cachedService = new ShortUrlService(
                shortUrlRepository,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC),
                new RandomShortCodeGenerator(),
                new DefaultExpirationPolicy(),
                mockCounter,
                mockRedis
        );

        cachedService.evictCache("code1");

        verify(mockRedis).delete("url:target:code1");
        verify(mockCounter).evict("code1");
    }

    @Test
    @DisplayName("Should return click count for owner and admin")
    void getClickCount_OwnerAndAdmin_Success() {
        User owner = new User("owner@example.com", "hash", Role.CLIENT);
        owner.setId(10L);
        ShortUrl url = new ShortUrl(1L, "owner-code", "https://example.com", owner, null, 12L);
        when(shortUrlRepository.findByShortCode("owner-code")).thenReturn(Optional.of(url));

        long countForOwner = shortUrlService.getClickCount("owner-code", owner);
        assertThat(countForOwner).isEqualTo(12L);

        User admin = new User("admin@example.com", "hash", Role.ADMIN);
        admin.setId(99L);
        long countForAdmin = shortUrlService.getClickCount("owner-code", admin);
        assertThat(countForAdmin).isEqualTo(12L);
    }

    @Test
    @DisplayName("Should throw AccessDeniedException when client requests click count for another user's URL")
    void getClickCount_ClientDeniedForOtherUser() {
        User owner = new User("owner@example.com", "hash", Role.CLIENT);
        owner.setId(10L);
        User other = new User("other@example.com", "hash", Role.CLIENT);
        other.setId(11L);

        ShortUrl url = new ShortUrl(1L, "owner-code", "https://example.com", owner, null, 12L);
        when(shortUrlRepository.findByShortCode("owner-code")).thenReturn(Optional.of(url));

        assertThatThrownBy(() -> shortUrlService.getClickCount("owner-code", other))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("Access is denied");
    }

    @Test
    @DisplayName("Should negative-cache missing and expired short codes in Redis to avoid repeated DB lookups")
    void getOriginalUrl_NegativeCache_AvoidsRepeatedDbQueries() {
        RedisService mockRedis = mock(RedisService.class);
        AtomicClickCounter mockCounter = mock(AtomicClickCounter.class);
        ShortUrlService cachedService = new ShortUrlService(
                shortUrlRepository,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC),
                new RandomShortCodeGenerator(),
                new DefaultExpirationPolicy(),
                mockCounter,
                mockRedis
        );

        when(mockRedis.get("url:target:missing")).thenReturn(Optional.empty());
        when(mockRedis.get("url:negative:missing"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of("NOT_FOUND"));
        when(shortUrlRepository.findByShortCode("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> cachedService.getOriginalUrl("missing"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> cachedService.getOriginalUrl("missing"))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(shortUrlRepository, org.mockito.Mockito.times(1)).findByShortCode("missing");
        verify(mockRedis).set("url:negative:missing", "NOT_FOUND", Duration.ofSeconds(60));

        when(mockRedis.get("url:target:exp")).thenReturn(Optional.empty());
        when(mockRedis.get("url:negative:exp")).thenReturn(Optional.of("EXPIRED"));
        assertThatThrownBy(() -> cachedService.getOriginalUrl("exp"))
                .isInstanceOf(UrlExpiredException.class);
        verify(shortUrlRepository, never()).findByShortCode("exp");
    }

    @Test
    @DisplayName("Should skip caching target URL with sub-millisecond remaining TTL and evict negative cache on create")
    void createShortUrl_EvictsNegativeCacheAndSkipsSubMillisecondCacheTtl() {
        RedisService mockRedis = mock(RedisService.class);
        AtomicClickCounter mockCounter = mock(AtomicClickCounter.class);
        ShortUrlService cachedService = new ShortUrlService(
                shortUrlRepository,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC),
                new RandomShortCodeGenerator(),
                new DefaultExpirationPolicy(),
                mockCounter,
                mockRedis
        );

        User owner = new User("owner@example.com", "hash", Role.CLIENT);
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/tiny-ttl", "tiny", FIXED_NOW.plusNanos(500_000));
        when(shortUrlRepository.existsByShortCode("tiny")).thenReturn(false);
        when(shortUrlRepository.getNextSequenceValue()).thenReturn(1L);
        when(shortUrlRepository.save(any(ShortUrl.class))).thenAnswer(inv -> inv.getArgument(0));

        cachedService.createShortUrl(request, owner);

        verify(mockRedis).delete("url:negative:tiny");
        verify(mockRedis, never()).set(eq("url:target:tiny"), anyString(), any(Duration.class));
    }

    @Test
    @DisplayName("Should fail fast with ShortCodeConflictException when generated short code collides for all attempts")
    void createShortUrl_ExhaustedCollisionRetries_ThrowsShortCodeConflictException() {
        ShortCodeGenerator collidingGenerator = mock(ShortCodeGenerator.class);
        when(collidingGenerator.generate()).thenReturn("dup1234");
        ShortUrlService boundedService = new ShortUrlService(
                shortUrlRepository,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC),
                collidingGenerator,
                new DefaultExpirationPolicy(),
                null,
                null
        );

        when(shortUrlRepository.existsByShortCode("dup1234")).thenReturn(true);

        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/exhausted", null);
        assertThatThrownBy(() -> boundedService.createShortUrl(request))
                .isInstanceOf(ShortCodeConflictException.class)
                .hasMessageContaining("after 5 attempts");

        verify(shortUrlRepository, org.mockito.Mockito.times(5)).existsByShortCode("dup1234");
        verify(shortUrlRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should reject reserved custom short codes case-insensitively")
    void createShortUrl_ReservedCustomCode_ThrowsIllegalArgumentException() {
        User user = new User("user@example.com", "hash", Role.CLIENT);
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/docs", "Login");

        assertThatThrownBy(() -> shortUrlService.createShortUrl(request, user))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Short code 'Login' is reserved and cannot be used");

        verify(shortUrlRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should regenerate when generated short code matches a reserved word")
    void createShortUrl_GeneratedCodeReserved_Regenerates() {
        ShortCodeGenerator generator = mock(ShortCodeGenerator.class);
        when(generator.generate()).thenReturn("health", "safe123");
        ShortUrlService serviceWithGenerator = new ShortUrlService(
                shortUrlRepository,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC),
                generator,
                new DefaultExpirationPolicy(),
                null,
                null
        );

        when(shortUrlRepository.getNextSequenceValue()).thenReturn(10L);
        when(shortUrlRepository.existsByShortCode("safe123")).thenReturn(false);
        when(shortUrlRepository.save(any(ShortUrl.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ShortUrlResponse response = serviceWithGenerator.createShortUrl(
                new CreateShortUrlRequest("https://example.com/health-check", null));

        assertThat(response.shortCode()).isEqualTo("safe123");
        verify(shortUrlRepository, never()).existsByShortCode("health");
    }
}
