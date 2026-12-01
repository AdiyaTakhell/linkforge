package io.github.adiyaTakhell.dashboard.dto;

import io.github.adiyaTakhell.url.ShortUrl;

import java.time.Instant;

public record AdminShortUrlResponse(
        Long id,
        String shortCode,
        String originalUrl,
        Instant createdAt,
        Instant expiresAt,
        Long clickCount,
        boolean isExpired,
        Long userId,
        String userEmail
) {
    public static AdminShortUrlResponse from(ShortUrl url, Instant now) {
        boolean expired = url.isExpired(now != null ? now : Instant.now());
        Long uId = url.getUser() != null ? url.getUser().getId() : null;
        String uEmail = url.getUser() != null ? url.getUser().getEmail() : null;
        return new AdminShortUrlResponse(
                url.getId(),
                url.getShortCode(),
                url.getOriginalUrl(),
                url.getCreatedAt(),
                url.getExpiresAt(),
                url.getClickCount() != null ? url.getClickCount() : 0L,
                expired,
                uId,
                uEmail
        );
    }
}
