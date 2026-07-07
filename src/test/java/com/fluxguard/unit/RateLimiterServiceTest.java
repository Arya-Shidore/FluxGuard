package com.fluxguard.unit;

import com.fluxguard.annotation.Algorithm;
import com.fluxguard.annotation.KeyStrategy;
import com.fluxguard.dto.RateLimitConfig;
import com.fluxguard.dto.RateLimitResult;
import com.fluxguard.service.MetricsService;
import com.fluxguard.service.RateLimiterService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link RateLimiterService}.
 *
 * Split into:
 *  - Key resolution tests (no Redis — pure Java logic)
 *  - Evaluate tests using manually stubbed service
 */
class RateLimiterServiceTest {

    // We create stubs manually to avoid Mockito inline-mock restrictions on macOS JVM 17
    private StubRedisTemplate    redisTemplate;
    private DefaultRedisScript<List> tokenBucketScript;
    private DefaultRedisScript<List> slidingWindowScript;
    private MetricsService       metricsService;
    private RateLimiterService   rateLimiterService;

    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        redisTemplate       = new StubRedisTemplate();
        tokenBucketScript   = new DefaultRedisScript<>();
        slidingWindowScript = new DefaultRedisScript<>();
        metricsService      = new MetricsService(new SimpleMeterRegistry());

        rateLimiterService = new RateLimiterService(
                redisTemplate, tokenBucketScript, slidingWindowScript, metricsService);

        request = new MockHttpServletRequest();
        request.addHeader("X-User-Id", "unit-test-user");
        request.setRemoteAddr("127.0.0.1");
    }

    // ── Key Resolution ───────────────────────────────────────────────────────

    @Test
    @DisplayName("resolveKey: USER_ID strategy extracts X-User-Id header")
    void resolveKey_userId_extractsHeader() {
        String key = rateLimiterService.resolveKey(
                KeyStrategy.USER_ID, request, "test-endpoint", Algorithm.TOKEN_BUCKET);

        assertThat(key).startsWith("fg:tb:");
        assertThat(key).contains("unit-test-user");
        assertThat(key).contains("test-endpoint");
    }

    @Test
    @DisplayName("resolveKey: USER_ID falls back to 'anonymous' when header absent")
    void resolveKey_userId_fallsBackToAnonymous() {
        MockHttpServletRequest noHeaderReq = new MockHttpServletRequest();
        String key = rateLimiterService.resolveKey(
                KeyStrategy.USER_ID, noHeaderReq, "test", Algorithm.TOKEN_BUCKET);

        assertThat(key).contains("anonymous");
    }

    @Test
    @DisplayName("resolveKey: IP_ADDRESS strategy uses X-Forwarded-For (first IP)")
    void resolveKey_ipAddress_usesForwardedFor() {
        request.addHeader("X-Forwarded-For", "203.0.113.42, 10.0.0.1");
        String key = rateLimiterService.resolveKey(
                KeyStrategy.IP_ADDRESS, request, "test", Algorithm.SLIDING_WINDOW);

        assertThat(key).startsWith("fg:sw:");
        assertThat(key).contains("203.0.113.42");
    }

    @Test
    @DisplayName("resolveKey: API_KEY strategy extracts X-Api-Key header")
    void resolveKey_apiKey_extractsHeader() {
        request.addHeader("X-Api-Key", "sk-abc123");
        String key = rateLimiterService.resolveKey(
                KeyStrategy.API_KEY, request, "test", Algorithm.TOKEN_BUCKET);

        assertThat(key).contains("sk-abc123");
    }

    @Test
    @DisplayName("resolveKey: TOKEN_BUCKET uses fg:tb: prefix, SLIDING_WINDOW uses fg:sw:")
    void resolveKey_algorithmPrefix() {
        String tbKey = rateLimiterService.resolveKey(
                KeyStrategy.USER_ID, request, "e", Algorithm.TOKEN_BUCKET);
        String swKey = rateLimiterService.resolveKey(
                KeyStrategy.USER_ID, request, "e", Algorithm.SLIDING_WINDOW);

        assertThat(tbKey).startsWith("fg:tb:");
        assertThat(swKey).startsWith("fg:sw:");
    }

    // ── Result mapping ───────────────────────────────────────────────────────

    @Test
    @DisplayName("TOKEN_BUCKET: returned allowed result when script returns [1, 9, 0]")
    void evaluate_tokenBucket_allowed() {
        redisTemplate.setNextResult(List.of(1L, 9L, 0L));

        RateLimitResult result = rateLimiterService.evaluate(buildTokenBucketConfig(), request);

        assertThat(result.allowed()).isTrue();
        assertThat(result.remaining()).isEqualTo(9L);
        assertThat(result.retryAfterMs()).isEqualTo(0L);
        assertThat(result.algorithm()).isEqualTo(Algorithm.TOKEN_BUCKET);
    }

    @Test
    @DisplayName("TOKEN_BUCKET: returns rejected result when script returns [0, 0, 500]")
    void evaluate_tokenBucket_rejected() {
        redisTemplate.setNextResult(List.of(0L, 0L, 500L));

        RateLimitResult result = rateLimiterService.evaluate(buildTokenBucketConfig(), request);

        assertThat(result.allowed()).isFalse();
        assertThat(result.retryAfterMs()).isEqualTo(500L);
    }

    @Test
    @DisplayName("SLIDING_WINDOW: returns allowed result when script returns [1, 4, 0]")
    void evaluate_slidingWindow_allowed() {
        redisTemplate.setNextResult(List.of(1L, 4L, 0L));

        RateLimitResult result = rateLimiterService.evaluate(buildSlidingWindowConfig(), request);

        assertThat(result.allowed()).isTrue();
        assertThat(result.remaining()).isEqualTo(4L);
        assertThat(result.algorithm()).isEqualTo(Algorithm.SLIDING_WINDOW);
    }

    @Test
    @DisplayName("SLIDING_WINDOW: returns rejected result when script returns [0, 0, 8000]")
    void evaluate_slidingWindow_rejected() {
        redisTemplate.setNextResult(List.of(0L, 0L, 8000L));

        RateLimitResult result = rateLimiterService.evaluate(buildSlidingWindowConfig(), request);

        assertThat(result.allowed()).isFalse();
        assertThat(result.retryAfterMs()).isEqualTo(8000L);
        assertThat(result.retryAfterSeconds()).isEqualTo(8L);
    }

    @Test
    @DisplayName("Null Redis response defaults to allowed=true (fail-open)")
    void evaluate_nullRedisResponse_failOpen() {
        redisTemplate.setNextResult(null);

        RateLimitResult result = rateLimiterService.evaluate(buildTokenBucketConfig(), request);

        assertThat(result.allowed()).isTrue();
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private RateLimitConfig buildTokenBucketConfig() {
        String key = rateLimiterService.resolveKey(
                KeyStrategy.USER_ID, request, "test", Algorithm.TOKEN_BUCKET);
        return RateLimitConfig.builder()
                .algorithm(Algorithm.TOKEN_BUCKET)
                .capacity(10)
                .refillRate(5)
                .keyStrategy(KeyStrategy.USER_ID)
                .resolvedKey(key)
                .build();
    }

    private RateLimitConfig buildSlidingWindowConfig() {
        String key = rateLimiterService.resolveKey(
                KeyStrategy.USER_ID, request, "test", Algorithm.SLIDING_WINDOW);
        return RateLimitConfig.builder()
                .algorithm(Algorithm.SLIDING_WINDOW)
                .limit(5)
                .windowSeconds(60)
                .keyStrategy(KeyStrategy.USER_ID)
                .resolvedKey(key)
                .build();
    }

    // ── Stub RedisTemplate ───────────────────────────────────────────────────

    /**
     * Manual stub for RedisTemplate — avoids Mockito inline mock restrictions on macOS JVM 17.
     * Returns preconfigured results from {@code execute()}.
     */
    @SuppressWarnings("unchecked")
    static class StubRedisTemplate extends RedisTemplate<String, Object> {
        private Object nextResult;

        public void setNextResult(Object result) { this.nextResult = result; }

        @Override
        public <T> T execute(org.springframework.data.redis.core.script.RedisScript<T> script,
                             java.util.List<String> keys, Object... args) {
            return (T) nextResult;
        }
    }
}
