package io.github.adiyaTakhell.url.dto;

import java.time.Instant;

public record ShortUrlResponse(
        String shortCode,
        String originalUrl,
        Instant createdAt,
        Instant expiresAt,
        Long clickCount
) {
    public ShortUrlResponse(String shortCode, String originalUrl, Instant createdAt) {
        this(shortCode, originalUrl, createdAt, null, 0L);
    }

    public ShortUrlResponse(String shortCode, String originalUrl, Instant createdAt, Instant expiresAt) {
        this(shortCode, originalUrl, createdAt, expiresAt, 0L);
    }

    public static ShortUrlResponse from(io.github.adiyaTakhell.url.ShortUrl shortUrl) {
        return new ShortUrlResponse(
                shortUrl.getShortCode(),
                shortUrl.getOriginalUrl(),
                shortUrl.getCreatedAt(),
                shortUrl.getExpiresAt(),
                shortUrl.getClickCount() != null ? shortUrl.getClickCount() : 0L
        );
    }
}
