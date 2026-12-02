package io.github.adiyaTakhell.ratelimit;

/**
 * Contract for per-client rate limiting decisions.
 */
public interface RateLimiter {

    RateLimitResult tryConsume(String clientKey);

    long getCapacity();
}
