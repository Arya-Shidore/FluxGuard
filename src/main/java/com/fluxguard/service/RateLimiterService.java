package com.fluxguard.service;

import com.fluxguard.annotation.Algorithm;
import com.fluxguard.annotation.KeyStrategy;
import com.fluxguard.dto.RateLimitConfig;
import com.fluxguard.dto.RateLimitResult;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;

/**
 * Core rate-limiting service.
 *
 * <p>Orchestrates the two Lua scripts (token bucket / sliding window) and
 * converts their results into {@link RateLimitResult} objects.  All Redis
 * calls are atomic EVAL operations — zero counter drift under any concurrency.</p>
 *
 * <h3>Key format</h3>
 * <pre>
 *   fg:tb:{identity}:{endpoint}   — token bucket
 *   fg:sw:{identity}:{endpoint}   — sliding window
 * </pre>
 */
@Service
public class RateLimiterService {

    private static final Logger log = LoggerFactory.getLogger(RateLimiterService.class);

    private static final String KEY_PREFIX_TB = "fg:tb:";
    private static final String KEY_PREFIX_SW = "fg:sw:";

    private final RedisTemplate<String, Object> redisTemplate;
    private final DefaultRedisScript<List>       tokenBucketScript;
    private final DefaultRedisScript<List>       slidingWindowScript;
    private final MetricsService                 metricsService;

    @Autowired
    public RateLimiterService(
            RedisTemplate<String, Object> redisTemplate,
            @Qualifier("tokenBucketScript")   DefaultRedisScript<List> tokenBucketScript,
            @Qualifier("slidingWindowScript")  DefaultRedisScript<List> slidingWindowScript,
            MetricsService metricsService) {
        this.redisTemplate       = redisTemplate;
        this.tokenBucketScript   = tokenBucketScript;
        this.slidingWindowScript = slidingWindowScript;
        this.metricsService      = metricsService;
    }

    // ── Public API ───────────────────────────────────────────────────────────

    /**
     * Evaluates the rate limit for one request.
     *
     * @param config  Resolved configuration (algorithm + thresholds + Redis key).
     * @param request Current HTTP request (used for IP fallback only).
     * @return {@link RateLimitResult} — callers may inspect {@code allowed}.
     */
    public RateLimitResult evaluate(RateLimitConfig config, HttpServletRequest request) {
        long startNs = System.nanoTime();

        RateLimitResult result = switch (config.getAlgorithm()) {
            case TOKEN_BUCKET   -> evaluateTokenBucket(config);
            case SLIDING_WINDOW -> evaluateSlidingWindow(config);
        };

        long elapsedNs = System.nanoTime() - startNs;
        metricsService.recordRedisLatency(elapsedNs, config.getAlgorithm());
        metricsService.recordRequest(
                extractEndpointFromKey(config.getResolvedKey()),
                config.getAlgorithm(),
                result.allowed());
        metricsService.recordRemainingTokens(
                config.getResolvedKey(), result.remaining(), config.getAlgorithm());

        log.debug("[FluxGuard] key={} algo={} allowed={} remaining={} retryAfterMs={}",
                config.getResolvedKey(), config.getAlgorithm(),
                result.allowed(), result.remaining(), result.retryAfterMs());

        return result;
    }

    // ── Key Resolution ───────────────────────────────────────────────────────

    /**
     * Builds the fully-qualified Redis key for a request.
     */
    public String resolveKey(KeyStrategy strategy,
                             HttpServletRequest request,
                             String endpointTag,
                             Algorithm algorithm) {
        String identity = switch (strategy) {
            case USER_ID    -> getHeader(request, "X-User-Id", "anonymous");
            case API_KEY    -> getHeader(request, "X-Api-Key", "anonymous");
            case IP_ADDRESS -> resolveClientIp(request);
        };

        String prefix = algorithm == Algorithm.TOKEN_BUCKET ? KEY_PREFIX_TB : KEY_PREFIX_SW;
        return prefix + identity + ":" + sanitizeEndpoint(endpointTag);
    }

    // ── Token Bucket ─────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private RateLimitResult evaluateTokenBucket(RateLimitConfig config) {
        String key = config.getResolvedKey();

        List<Long> result = (List<Long>) redisTemplate.execute(
                tokenBucketScript,
                Collections.singletonList(key),
                String.valueOf(config.getCapacity()),
                String.valueOf(config.getRefillRate()),
                String.valueOf(System.currentTimeMillis()),
                "1"
        );

        if (result == null || result.size() < 3) {
            log.warn("[FluxGuard] Unexpected Redis response for key={}", key);
            return RateLimitResult.allowed(0, Algorithm.TOKEN_BUCKET, key);
        }

        boolean allowed    = result.get(0) == 1L;
        long    remaining  = result.get(1);
        long    retryAfter = result.get(2);

        return allowed
                ? RateLimitResult.allowed(remaining, Algorithm.TOKEN_BUCKET, key)
                : RateLimitResult.rejected(retryAfter, Algorithm.TOKEN_BUCKET, key);
    }

    // ── Sliding Window ───────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private RateLimitResult evaluateSlidingWindow(RateLimitConfig config) {
        String key      = config.getResolvedKey();
        long   windowMs = (long) config.getWindowSeconds() * 1000L;

        List<Long> result = (List<Long>) redisTemplate.execute(
                slidingWindowScript,
                Collections.singletonList(key),
                String.valueOf(config.getLimit()),
                String.valueOf(windowMs),
                String.valueOf(System.currentTimeMillis())
        );

        if (result == null || result.size() < 3) {
            log.warn("[FluxGuard] Unexpected Redis response for key={}", key);
            return RateLimitResult.allowed(0, Algorithm.SLIDING_WINDOW, key);
        }

        boolean allowed    = result.get(0) == 1L;
        long    remaining  = result.get(1);
        long    retryAfter = result.get(2);

        return allowed
                ? RateLimitResult.allowed(remaining, Algorithm.SLIDING_WINDOW, key)
                : RateLimitResult.rejected(retryAfter, Algorithm.SLIDING_WINDOW, key);
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private String getHeader(HttpServletRequest request, String header, String fallback) {
        String value = request.getHeader(header);
        return (value != null && !value.isBlank()) ? value.trim() : fallback;
    }

    private String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    private String sanitizeEndpoint(String tag) {
        return tag.replaceAll("[^a-zA-Z0-9_\\-./]", "_");
    }

    private String extractEndpointFromKey(String key) {
        int count = 0, third = -1;
        for (int i = 0; i < key.length(); i++) {
            if (key.charAt(i) == ':') {
                count++;
                if (count == 2) { third = i; break; }
            }
        }
        if (third < 0) return key;
        int fourth = key.indexOf(':', third + 1);
        return fourth < 0 ? key.substring(third + 1) : key.substring(fourth + 1);
    }
}
