package com.fluxguard.service;

import com.fluxguard.annotation.Algorithm;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

/**
 * Central metrics recorder for FluxGuard.
 * All Micrometer interactions are funnelled through here to keep the
 * rest of the codebase free of metrics boilerplate.
 */
@Service
public class MetricsService {

    private final MeterRegistry registry;

    @Autowired
    public MetricsService(MeterRegistry registry) {
        this.registry = registry;
    }

    // ── Request counter ──────────────────────────────────────────────────────

    /**
     * Records one request evaluation.
     *
     * @param endpoint  Short path label (e.g. "/api/demo").
     * @param algorithm Which algorithm evaluated the request.
     * @param allowed   {@code true} = passed, {@code false} = rejected (429).
     */
    public void recordRequest(String endpoint, Algorithm algorithm, boolean allowed) {
        Counter.builder("fluxguard_requests_total")
                .description("Total requests evaluated by FluxGuard")
                .tag("endpoint",  sanitize(endpoint))
                .tag("algorithm", algorithm.name())
                .tag("status",    allowed ? "allowed" : "rejected")
                .register(registry)
                .increment();

        if (!allowed) {
            Counter.builder("fluxguard_rate_limit_exceeded_total")
                    .description("Requests rejected due to rate limit (HTTP 429)")
                    .tag("endpoint",  sanitize(endpoint))
                    .tag("algorithm", algorithm.name())
                    .register(registry)
                    .increment();
        }
    }

    // ── Redis latency ────────────────────────────────────────────────────────

    /**
     * Records the duration of a Redis Lua EVAL round-trip.
     *
     * @param durationNanos Wall-clock time in nanoseconds.
     * @param algorithm     Which Lua script was executed.
     */
    public void recordRedisLatency(long durationNanos, Algorithm algorithm) {
        Timer.builder("fluxguard_redis_latency_seconds")
                .description("Redis Lua EVAL round-trip latency")
                .tag("algorithm", algorithm.name())
                .publishPercentiles(0.50, 0.95, 0.99)
                .register(registry)
                .record(durationNanos, TimeUnit.NANOSECONDS);
    }

    // ── AOP aspect overhead ──────────────────────────────────────────────────

    /**
     * Records the total overhead introduced by the rate-limit AOP aspect.
     */
    public void recordAspectLatency(long durationNanos, String endpoint) {
        Timer.builder("fluxguard_aspect_latency_seconds")
                .description("Total AOP overhead per request")
                .tag("endpoint", sanitize(endpoint))
                .publishPercentiles(0.50, 0.95, 0.99)
                .register(registry)
                .record(durationNanos, TimeUnit.NANOSECONDS);
    }

    // ── Remaining tokens ─────────────────────────────────────────────────────

    public void recordRemainingTokens(String redisKey, long remaining, Algorithm algorithm) {
        Counter.builder("fluxguard_tokens_remaining_total")
                .description("Cumulative remaining tokens/requests reported by limiter")
                .tag("algorithm", algorithm.name())
                .register(registry)
                .increment(Math.max(0, remaining));
    }

    // ── Helper ───────────────────────────────────────────────────────────────

    private String sanitize(String endpoint) {
        if (endpoint == null) return "unknown";
        return endpoint.replaceAll("[{}]", "_").replace("//", "/");
    }
}
