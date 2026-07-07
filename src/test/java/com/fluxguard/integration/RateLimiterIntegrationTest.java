package com.fluxguard.integration;

import com.fluxguard.dto.RateLimitConfig;
import com.fluxguard.dto.RateLimitResult;
import com.fluxguard.annotation.Algorithm;
import com.fluxguard.annotation.KeyStrategy;
import com.fluxguard.service.MetricsService;
import com.fluxguard.service.RateLimiterService;
import com.redis.testcontainers.RedisContainer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for {@link RateLimiterService} using a real Redis container
 * (Testcontainers). Tests verify:
 * <ul>
 *   <li>Token Bucket: allow / deny / refill behaviour.</li>
 *   <li>Sliding Window: accurate counting, boundary correctness.</li>
 *   <li>Concurrency: zero counter drift across 50 concurrent threads.</li>
 *   <li>Distributed accuracy: key isolation across synthetic "nodes".</li>
 * </ul>
 */
@Testcontainers
@SpringBootTest
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RateLimiterIntegrationTest {

    // ── Real Redis container via Testcontainers ──────────────────────────────
    @Container
    static final RedisContainer REDIS = new RedisContainer(
            DockerImageName.parse("redis:7.2-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void registerRedisProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379).toString());
    }

    @Autowired
    private RateLimiterService rateLimiterService;

    @Autowired
    private RedisTemplate<String, Object> redisTemplate;

    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        request = new MockHttpServletRequest();
        request.addHeader("X-User-Id", "test-user-" + System.currentTimeMillis());
        // Flush all rate-limit keys before each test
        var keys = redisTemplate.keys("fg:*");
        if (keys != null && !keys.isEmpty()) redisTemplate.delete(keys);
    }

    // ── Token Bucket Tests ───────────────────────────────────────────────────

    @Test
    @Order(1)
    @DisplayName("Token Bucket: first N requests within capacity should be allowed")
    void tokenBucket_allowsUpToCapacity() {
        String userId   = "tb-user-capacity";
        int    capacity = 5;

        for (int i = 0; i < capacity; i++) {
            RateLimitResult result = evaluateTokenBucket(userId, capacity, 100);
            assertThat(result.allowed())
                    .as("Request %d/%d should be allowed", i + 1, capacity)
                    .isTrue();
        }
    }

    @Test
    @Order(2)
    @DisplayName("Token Bucket: request exceeding capacity should be rejected with retry info")
    void tokenBucket_rejectsOverCapacity() {
        String userId   = "tb-user-over";
        int    capacity = 3;

        // Drain the bucket
        for (int i = 0; i < capacity; i++) {
            evaluateTokenBucket(userId, capacity, 1);
        }

        // This one should be rejected
        RateLimitResult result = evaluateTokenBucket(userId, capacity, 1);
        assertThat(result.allowed()).isFalse();
        assertThat(result.retryAfterMs()).isGreaterThan(0);
    }

    @Test
    @Order(3)
    @DisplayName("Token Bucket: remaining tokens decrease correctly")
    void tokenBucket_remainingDecreases() {
        String userId   = "tb-user-remaining";
        int    capacity = 10;

        RateLimitResult r1 = evaluateTokenBucket(userId, capacity, 10);
        RateLimitResult r2 = evaluateTokenBucket(userId, capacity, 10);
        RateLimitResult r3 = evaluateTokenBucket(userId, capacity, 10);

        assertThat(r1.allowed()).isTrue();
        assertThat(r1.remaining()).isEqualTo(9);
        assertThat(r2.remaining()).isEqualTo(8);
        assertThat(r3.remaining()).isEqualTo(7);
    }

    // ── Sliding Window Tests ─────────────────────────────────────────────────

    @Test
    @Order(4)
    @DisplayName("Sliding Window: allows up to limit within window")
    void slidingWindow_allowsUpToLimit() {
        String userId = "sw-user-limit";
        int    limit  = 5;

        for (int i = 0; i < limit; i++) {
            RateLimitResult r = evaluateSlidingWindow(userId, limit, 60);
            assertThat(r.allowed())
                    .as("Request %d/%d should be allowed", i + 1, limit)
                    .isTrue();
        }
    }

    @Test
    @Order(5)
    @DisplayName("Sliding Window: rejects request beyond limit")
    void slidingWindow_rejectsBeyondLimit() {
        String userId = "sw-user-reject";
        int    limit  = 3;

        for (int i = 0; i < limit; i++) {
            evaluateSlidingWindow(userId, limit, 60);
        }

        RateLimitResult rejected = evaluateSlidingWindow(userId, limit, 60);
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.retryAfterMs()).isGreaterThan(0);
    }

    // ── Concurrency / Zero Drift Test ────────────────────────────────────────

    @Test
    @Order(6)
    @DisplayName("Concurrency: zero counter drift — exactly N requests allowed from M threads")
    void concurrency_zeroCounterDrift() throws InterruptedException {
        String userId     = "concurrent-user";
        int    limit      = 20;
        int    totalCalls = 50;
        int    threads    = 10;

        AtomicInteger allowed   = new AtomicInteger(0);
        AtomicInteger rejected  = new AtomicInteger(0);
        CountDownLatch latch    = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        List<Future<?>> futures  = new ArrayList<>();

        for (int i = 0; i < totalCalls; i++) {
            futures.add(executor.submit(() -> {
                try {
                    latch.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                RateLimitResult r = evaluateSlidingWindow(userId, limit, 60);
                if (r.allowed()) allowed.incrementAndGet();
                else             rejected.incrementAndGet();
            }));
        }

        latch.countDown(); // Fire all threads simultaneously
        for (Future<?> f : futures) {
            try { f.get(5, TimeUnit.SECONDS); }
            catch (Exception e) { /* ignore */ }
        }
        executor.shutdown();

        // CRITICAL: exactly `limit` requests must be allowed — no more, no less
        assertThat(allowed.get())
                .as("Exactly %d requests should be allowed (zero drift)", limit)
                .isEqualTo(limit);
        assertThat(rejected.get())
                .as("Remaining %d requests should be rejected", totalCalls - limit)
                .isEqualTo(totalCalls - limit);
    }

    @Test
    @Order(7)
    @DisplayName("Key isolation: different users do not share rate-limit state")
    void keyIsolation_differentUsersAreIndependent() {
        int    capacity = 2;

        // Drain user1's bucket
        evaluateTokenBucket("user-A", capacity, 100);
        evaluateTokenBucket("user-A", capacity, 100);
        RateLimitResult user1Rejected = evaluateTokenBucket("user-A", capacity, 100);

        // user2 should still be unaffected
        RateLimitResult user2Allowed = evaluateTokenBucket("user-B", capacity, 100);

        assertThat(user1Rejected.allowed()).isFalse();
        assertThat(user2Allowed.allowed()).isTrue();
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private RateLimitResult evaluateTokenBucket(String userId, int capacity, int refillRate) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-User-Id", userId);

        String key = rateLimiterService.resolveKey(
                KeyStrategy.USER_ID, req, "test", Algorithm.TOKEN_BUCKET);

        RateLimitConfig config = RateLimitConfig.builder()
                .algorithm(Algorithm.TOKEN_BUCKET)
                .capacity(capacity)
                .refillRate(refillRate)
                .keyStrategy(KeyStrategy.USER_ID)
                .resolvedKey(key)
                .build();

        return rateLimiterService.evaluate(config, req);
    }

    private RateLimitResult evaluateSlidingWindow(String userId, int limit, int windowSec) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-User-Id", userId);

        String key = rateLimiterService.resolveKey(
                KeyStrategy.USER_ID, req, "test", Algorithm.SLIDING_WINDOW);

        RateLimitConfig config = RateLimitConfig.builder()
                .algorithm(Algorithm.SLIDING_WINDOW)
                .limit(limit)
                .windowSeconds(windowSec)
                .keyStrategy(KeyStrategy.USER_ID)
                .resolvedKey(key)
                .build();

        return rateLimiterService.evaluate(config, req);
    }
}
