package io.github.adiyaTakhell.url;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Default expiration policy enforcing configurable maximum lifetime for anonymous links,
 * optional lifetime for authenticated links, and strict future-validation.
 */
@Component
public class DefaultExpirationPolicy implements ExpirationPolicy {

    private static final Logger logger = LoggerFactory.getLogger(DefaultExpirationPolicy.class);
    public static final Duration ANONYMOUS_MAX_TTL = Duration.ofHours(24);

    private final Duration anonymousMaxTtl;

    public DefaultExpirationPolicy() {
        this(ANONYMOUS_MAX_TTL.toMillis());
    }

    @Autowired
    public DefaultExpirationPolicy(@Value("${app.url.anonymous-max-ttl-ms:86400000}") long anonymousMaxTtlMs) {
        this.anonymousMaxTtl = anonymousMaxTtlMs > 0 ? Duration.ofMillis(anonymousMaxTtlMs) : ANONYMOUS_MAX_TTL;
    }

    @Override
    public Instant resolveExpiration(Instant createdAt, Instant requestedExpiresAt, boolean isAnonymous) {
        Instant expiresAt;
        if (isAnonymous) {
            Instant maxExpiration = createdAt.plus(anonymousMaxTtl);
            if (requestedExpiresAt == null) {
                expiresAt = maxExpiration;
            } else {
                if (requestedExpiresAt.isAfter(maxExpiration)) {
                    throw new IllegalArgumentException(anonymousMaxTtl.equals(ANONYMOUS_MAX_TTL)
                            ? "Anonymous short URLs cannot exceed 24 hours validity"
                            : "Anonymous short URLs cannot exceed configured validity of " + anonymousMaxTtl);
                }
                expiresAt = requestedExpiresAt;
            }
        } else {
            expiresAt = requestedExpiresAt;
        }

        if (expiresAt != null && !expiresAt.isAfter(createdAt)) {
            logger.warn("Rejecting short URL creation: expiresAt ({}) is not after createdAt ({})", expiresAt, createdAt);
            throw new IllegalArgumentException("Expiration date must be in the future");
        }

        return expiresAt;
    }
}
