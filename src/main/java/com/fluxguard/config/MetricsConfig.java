package com.fluxguard.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers custom Micrometer meters used throughout FluxGuard.
 *
 * <h3>Metrics exposed:</h3>
 * <ul>
 *   <li>{@code fluxguard_requests_total}         — All requests hitting the rate limiter</li>
 *   <li>{@code fluxguard_rate_limit_exceeded_total} — 429 rejections</li>
 *   <li>{@code fluxguard_redis_latency_seconds}  — Time spent in Lua EVAL calls</li>
 *   <li>{@code fluxguard_aspect_latency_seconds} — Total AOP overhead per request</li>
 * </ul>
 *
 * Endpoint + algorithm tags are applied dynamically in
 * {@link com.fluxguard.service.MetricsService}.
 */
@Configuration
public class MetricsConfig {

    /**
     * Baseline counter; tags (endpoint, algorithm, status) added at record time.
     */
    @Bean
    public Counter.Builder rateLimitRequestsCounter(MeterRegistry registry) {
        return Counter.builder("fluxguard_requests_total")
                .description("Total requests evaluated by FluxGuard rate limiter")
                .tag("app", "fluxguard");
    }

    /**
     * Counter for rejected (HTTP 429) requests.
     */
    @Bean
    public Counter.Builder rateLimitExceededCounter(MeterRegistry registry) {
        return Counter.builder("fluxguard_rate_limit_exceeded_total")
                .description("Total requests rejected due to rate limiting (HTTP 429)");
    }

    /**
     * Timer for Redis Lua EVAL round-trip latency.
     */
    @Bean
    public Timer.Builder redisLatencyTimer(MeterRegistry registry) {
        return Timer.builder("fluxguard_redis_latency_seconds")
                .description("Time spent executing Redis Lua scripts (EVAL)")
                .publishPercentiles(0.50, 0.95, 0.99);
    }

    /**
     * Timer for total AOP aspect overhead (including key resolution + metrics).
     */
    @Bean
    public Timer.Builder aspectLatencyTimer(MeterRegistry registry) {
        return Timer.builder("fluxguard_aspect_latency_seconds")
                .description("Total overhead added by FluxGuard AOP aspect per request")
                .publishPercentiles(0.50, 0.95, 0.99);
    }
}
