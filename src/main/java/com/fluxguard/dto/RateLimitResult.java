package com.fluxguard.dto;

import com.fluxguard.annotation.Algorithm;

/**
 * Immutable result returned by the rate-limiting Lua scripts.
 *
 * @param allowed      {@code true} when the request may proceed.
 * @param remaining    Remaining tokens / requests in the current window.
 * @param retryAfterMs Milliseconds until the client should retry (0 when allowed).
 * @param algorithm    Which algorithm produced this result.
 * @param redisKey     The Redis key that was evaluated.
 */
public record RateLimitResult(
        boolean allowed,
        long remaining,
        long retryAfterMs,
        Algorithm algorithm,
        String redisKey
) {

    /** Convenience factory for an allowed result. */
    public static RateLimitResult allowed(long remaining, Algorithm algorithm, String key) {
        return new RateLimitResult(true, remaining, 0L, algorithm, key);
    }

    /** Convenience factory for a rejected result. */
    public static RateLimitResult rejected(long retryAfterMs, Algorithm algorithm, String key) {
        return new RateLimitResult(false, 0L, retryAfterMs, algorithm, key);
    }

    /** Retry-After in whole seconds (for HTTP header). */
    public long retryAfterSeconds() {
        return (retryAfterMs + 999) / 1000;
    }
}
