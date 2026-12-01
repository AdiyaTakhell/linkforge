package io.github.adiyaTakhell.ratelimit;

/**
 * Result of evaluating a token bucket rate limit check.
 *
 * @param allowed           whether the request is permitted
 * @param remainingTokens   remaining whole tokens in the bucket after evaluation
 * @param retryAfterSeconds whole seconds to wait before retrying when rejected (0 when allowed)
 */
public record RateLimitResult(
        boolean allowed,
        long remainingTokens,
        long retryAfterSeconds
) {

    public static RateLimitResult permit(long remainingTokens) {
        return new RateLimitResult(true, Math.max(0L, remainingTokens), 0L);
    }

    public static RateLimitResult reject(long remainingTokens, long retryAfterMillis) {
        long retrySeconds = retryAfterMillis <= 0L ? 1L : (long) Math.ceil(retryAfterMillis / 1000.0);
        return new RateLimitResult(false, Math.max(0L, remainingTokens), retrySeconds);
    }
}
