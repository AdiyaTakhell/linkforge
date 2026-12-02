package io.github.adiyaTakhell.url.dto;

import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.URL;

import java.time.Instant;

public record CreateShortUrlRequest(
        @NotBlank(message = "Original URL must not be blank")
        @Size(max = 2048, message = "Original URL cannot exceed 2048 characters")
        @URL(message = "Original URL must be a valid URL")
        @Pattern(regexp = "^(?i)https?://.*", message = "Original URL must use http or https protocol")
        String originalUrl,

        @Size(max = 16, message = "Custom short code cannot exceed 16 characters")
        @Pattern(regexp = "^[a-zA-Z0-9_-]*$", message = "Custom short code must be alphanumeric with optional dashes or underscores")
        String customCode,

        @Future(message = "Expiration date must be in the future")
        Instant expiresAt
) {
    public CreateShortUrlRequest(String originalUrl, String customCode) {
        this(originalUrl, customCode, null);
    }
}
