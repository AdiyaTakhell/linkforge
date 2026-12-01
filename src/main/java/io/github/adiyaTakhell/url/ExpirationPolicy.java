package io.github.adiyaTakhell.url;

import java.time.Instant;

/**
 * Strategy interface for determining and validating short URL expiration timestamps.
 * Conforms to the GoF Strategy Pattern, separating expiration business logic from persistence.
 */
public interface ExpirationPolicy {

    /**
     * Resolves and validates the expiration timestamp for a short URL.
     *
     * @param createdAt creation timestamp of the short URL
     * @param requestedExpiresAt caller-requested expiration timestamp, if any
     * @param isAnonymous whether the URL is being created by an anonymous/unauthenticated user
     * @return resolved expiration timestamp, or null if the URL does not expire
     * @throws IllegalArgumentException if the expiration is invalid or exceeds allowed validity
     */
    Instant resolveExpiration(Instant createdAt, Instant requestedExpiresAt, boolean isAnonymous);
}
