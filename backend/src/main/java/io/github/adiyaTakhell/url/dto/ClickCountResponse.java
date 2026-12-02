package io.github.adiyaTakhell.url.dto;

public record ClickCountResponse(
        String shortCode,
        long clickCount
) {
}
