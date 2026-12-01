package io.github.adiyaTakhell.ratelimit;

/**
 * Contract for per-client rate limiting decisions.
 */
public interface RateLimiter {

    /**
     * Evaluates and consumes a token for the given client key (e.g., IP address).
     *
     * @param clientKey unique client identifier
     * @return rate limit evaluation result
     */
    RateLimitResult tryConsume(String clientKey);

    /**
     * Returns the configured bucket capacity.
     *
     * @return maximum bucket capacity
     */
    long getCapacity();
}
