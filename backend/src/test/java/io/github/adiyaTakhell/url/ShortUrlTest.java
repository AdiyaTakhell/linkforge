package io.github.adiyaTakhell.url;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ShortUrlTest {

    @Test
    @DisplayName("expiresAt = null: URL never expires")
    void isExpired_WhenExpiresAtIsNull_ReturnsFalse() {
        ShortUrl shortUrl = new ShortUrl(1L, "abc", "https://example.com", null, null);

        assertThat(shortUrl.isExpired(Instant.now())).isFalse();
        assertThat(shortUrl.isExpired(Instant.MAX)).isFalse();
        assertThat(shortUrl.isExpired(Instant.MIN)).isFalse();
    }

    @Test
    @DisplayName("Future expiration timestamp: URL remains active")
    void isExpired_WhenExpiresAtIsInFuture_ReturnsFalse() {
        Instant now = Instant.parse("2026-01-01T12:00:00Z");
        Instant future = Instant.parse("2026-01-01T12:00:01Z");
        ShortUrl shortUrl = new ShortUrl(1L, "abc", "https://example.com", null, future);

        assertThat(shortUrl.isExpired(now)).isFalse();
    }

    @Test
    @DisplayName("Past expiration timestamp: URL is expired")
    void isExpired_WhenExpiresAtIsInPast_ReturnsTrue() {
        Instant now = Instant.parse("2026-01-01T12:00:00Z");
        Instant past = Instant.parse("2026-01-01T11:59:59Z");
        ShortUrl shortUrl = new ShortUrl(1L, "abc", "https://example.com", null, past);

        assertThat(shortUrl.isExpired(now)).isTrue();
    }

    @Test
    @DisplayName("At the exact expiration timestamp: URL is expired")
    void isExpired_WhenAtExactExpirationTimestamp_ReturnsTrue() {
        Instant exactTime = Instant.parse("2026-01-01T12:00:00Z");
        ShortUrl shortUrl = new ShortUrl(1L, "abc", "https://example.com", null, exactTime);

        assertThat(shortUrl.isExpired(exactTime)).isTrue();
    }

    @Test
    @DisplayName("PrePersist: Populates createdAt when null")
    void onPrePersist_WhenCreatedAtIsNull_SetsCreatedAt() {
        ShortUrl shortUrl = new ShortUrl(1L, "abc", "https://example.com");
        assertThat(shortUrl.getCreatedAt()).isNull();

        shortUrl.onPrePersist();

        assertThat(shortUrl.getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("PrePersist: Retains existing createdAt when already set")
    void onPrePersist_WhenCreatedAtAlreadySet_RetainsValue() {
        ShortUrl shortUrl = new ShortUrl(1L, "abc", "https://example.com");
        Instant customTime = Instant.parse("2026-05-01T10:00:00Z");
        shortUrl.setCreatedAt(customTime);

        shortUrl.onPrePersist();

        assertThat(shortUrl.getCreatedAt()).isEqualTo(customTime);
    }

    @Test
    @DisplayName("Builder: Builds ShortUrl entity correctly")
    void builder_ConstructsEntityProperly() {
        Instant now = Instant.now();
        Instant expires = now.plusSeconds(3600);
        ShortUrl shortUrl = ShortUrl.builder()
                .id(99L)
                .shortCode("build12")
                .originalUrl("https://example.com/built")
                .createdAt(now)
                .expiresAt(expires)
                .build();

        assertThat(shortUrl.getId()).isEqualTo(99L);
        assertThat(shortUrl.getShortCode()).isEqualTo("build12");
        assertThat(shortUrl.getOriginalUrl()).isEqualTo("https://example.com/built");
        assertThat(shortUrl.getCreatedAt()).isEqualTo(now);
        assertThat(shortUrl.getExpiresAt()).isEqualTo(expires);
        assertThat(shortUrl.getClickCount()).isEqualTo(0L);
    }

    @Test
    @DisplayName("ClickCount: Default is 0, incrementClickCount increments, toAtomicCounter returns atomic representation")
    void clickCount_Operations() {
        ShortUrl url = new ShortUrl("abc", "https://example.com");
        assertThat(url.getClickCount()).isEqualTo(0L);

        long c1 = url.incrementClickCount();
        assertThat(c1).isEqualTo(1L);
        assertThat(url.getClickCount()).isEqualTo(1L);

        long c2 = url.incrementClickCount();
        assertThat(c2).isEqualTo(2L);
        assertThat(url.getClickCount()).isEqualTo(2L);

        assertThat(url.toAtomicCounter().get()).isEqualTo(2L);

        url.setClickCount(10L);
        assertThat(url.getClickCount()).isEqualTo(10L);
        assertThat(url.toAtomicCounter().get()).isEqualTo(10L);
    }

    @Test
    @DisplayName("Builder: Correctly sets custom clickCount")
    void builder_WithClickCount() {
        ShortUrl url = ShortUrl.builder()
                .shortCode("cnt123")
                .originalUrl("https://example.com")
                .clickCount(42L)
                .build();

        assertThat(url.getClickCount()).isEqualTo(42L);
    }
}
