package com.fluxguard.exception;

import com.fluxguard.annotation.Algorithm;

/**
 * Thrown by {@link com.fluxguard.service.RateLimiterService} when a request
 * exceeds its configured rate limit.
 *
 * <p>Caught by {@link com.fluxguard.exception.GlobalExceptionHandler} which converts
 * it into an HTTP 429 response with standard rate-limit headers.</p>
 */
public class RateLimitExceededException extends RuntimeException {

    private final long remaining;
    private final long retryAfterMs;
    private final Algorithm algorithm;
    private final String redisKey;

    public RateLimitExceededException(long retryAfterMs, Algorithm algorithm, String redisKey) {
        super("Rate limit exceeded for key: " + redisKey);
        this.remaining    = 0L;
        this.retryAfterMs = retryAfterMs;
        this.algorithm    = algorithm;
        this.redisKey     = redisKey;
    }

    public long getRemaining()      { return remaining; }
    public long getRetryAfterMs()   { return retryAfterMs; }
    public Algorithm getAlgorithm() { return algorithm; }
    public String getRedisKey()     { return redisKey; }

    /** Retry-After in whole seconds (ceiling). */
    public long retryAfterSeconds() {
        return (retryAfterMs + 999) / 1000;
    }
}
