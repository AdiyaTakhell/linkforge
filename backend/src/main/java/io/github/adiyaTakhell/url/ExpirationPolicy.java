package io.github.adiyaTakhell.url;

import java.time.Instant;

public interface ExpirationPolicy {

    /**
     * Returns null when the URL does not expire; throws IllegalArgumentException if invalid or past max lifetime.
     */
    Instant resolveExpiration(Instant createdAt, Instant requestedExpiresAt, boolean isAnonymous);
}
