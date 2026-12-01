package io.github.adiyaTakhell.url;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DefaultExpirationPolicyTest {

    private final DefaultExpirationPolicy policy = new DefaultExpirationPolicy();
    private final Instant now = Instant.parse("2026-11-22T00:00:00Z");

    @Test
    @DisplayName("Anonymous user with null expiration defaults to 24 hours")
    void resolveExpiration_AnonymousNull_DefaultsTo24Hours() {
        Instant expiresAt = policy.resolveExpiration(now, null, true);

        assertThat(expiresAt).isEqualTo(now.plus(Duration.ofHours(24)));
    }

    @Test
    @DisplayName("Anonymous user within 24 hours validity succeeds")
    void resolveExpiration_AnonymousWithin24Hours_Succeeds() {
        Instant requested = now.plus(Duration.ofHours(12));
        Instant expiresAt = policy.resolveExpiration(now, requested, true);

        assertThat(expiresAt).isEqualTo(requested);
    }

    @Test
    @DisplayName("Anonymous user exceeding 24 hours throws IllegalArgumentException")
    void resolveExpiration_AnonymousExceeds24Hours_ThrowsException() {
        Instant requested = now.plus(Duration.ofHours(25));

        assertThatThrownBy(() -> policy.resolveExpiration(now, requested, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Anonymous short URLs cannot exceed 24 hours validity");
    }

    @Test
    @DisplayName("Authenticated user with null expiration does not expire")
    void resolveExpiration_AuthenticatedNull_ReturnsNull() {
        Instant expiresAt = policy.resolveExpiration(now, null, false);

        assertThat(expiresAt).isNull();
    }

    @Test
    @DisplayName("Authenticated user can exceed 24 hours validity")
    void resolveExpiration_AuthenticatedExceeds24Hours_Succeeds() {
        Instant requested = now.plus(Duration.ofDays(30));
        Instant expiresAt = policy.resolveExpiration(now, requested, false);

        assertThat(expiresAt).isEqualTo(requested);
    }

    @Test
    @DisplayName("Expiration equal to or before createdAt throws IllegalArgumentException")
    void resolveExpiration_NotAfterCreatedAt_ThrowsException() {
        assertThatThrownBy(() -> policy.resolveExpiration(now, now, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Expiration date must be in the future");

        assertThatThrownBy(() -> policy.resolveExpiration(now, now.minusSeconds(1), false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Expiration date must be in the future");
    }
}
