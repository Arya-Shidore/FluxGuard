package com.fluxguard.aspect;

import com.fluxguard.annotation.RateLimit;
import com.fluxguard.dto.RateLimitConfig;
import com.fluxguard.dto.RateLimitResult;
import com.fluxguard.exception.RateLimitExceededException;
import com.fluxguard.service.MetricsService;
import com.fluxguard.service.RateLimiterService;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Method;

/**
 * AOP aspect that intercepts methods annotated with {@link RateLimit}.
 *
 * <p>Execution flow per request:</p>
 * <ol>
 *   <li>Resolve the Redis key (identity + endpoint).</li>
 *   <li>Build a {@link RateLimitConfig} from annotation values.</li>
 *   <li>Delegate to {@link RateLimiterService#evaluate} (atomic Lua EVAL).</li>
 *   <li>Allow or throw {@link RateLimitExceededException}.</li>
 *   <li>Record total aspect overhead via {@link MetricsService}.</li>
 * </ol>
 */
@Aspect
@Component
public class RateLimitAspect {

    private static final Logger log = LoggerFactory.getLogger(RateLimitAspect.class);

    private final RateLimiterService rateLimiterService;
    private final MetricsService     metricsService;

    @Autowired
    public RateLimitAspect(RateLimiterService rateLimiterService, MetricsService metricsService) {
        this.rateLimiterService = rateLimiterService;
        this.metricsService     = metricsService;
    }

    @Around("@annotation(com.fluxguard.annotation.RateLimit)")
    public Object around(ProceedingJoinPoint pjp) throws Throwable {
        long aspectStart = System.nanoTime();

        // ── Resolve annotation ───────────────────────────────────────────────
        MethodSignature sig    = (MethodSignature) pjp.getSignature();
        Method          method = sig.getMethod();
        RateLimit       rl     = method.getAnnotation(RateLimit.class);

        // ── Obtain current HTTP request ──────────────────────────────────────
        HttpServletRequest request = currentRequest();

        // ── Build endpoint tag ───────────────────────────────────────────────
        String endpointTag = rl.keyPrefix().isBlank()
                ? pjp.getTarget().getClass().getSimpleName() + "#" + method.getName()
                : rl.keyPrefix();

        // ── Resolve the Redis key ────────────────────────────────────────────
        String redisKey = rateLimiterService.resolveKey(
                rl.keyStrategy(), request, endpointTag, rl.algorithm());

        // ── Build config snapshot ────────────────────────────────────────────
        RateLimitConfig config = RateLimitConfig.builder()
                .algorithm(rl.algorithm())
                .capacity(rl.capacity())
                .refillRate(rl.refillRate())
                .limit(rl.limit())
                .windowSeconds(rl.window())
                .keyStrategy(rl.keyStrategy())
                .resolvedKey(redisKey)
                .build();

        // ── Evaluate (atomic Redis EVAL) ─────────────────────────────────────
        RateLimitResult result = rateLimiterService.evaluate(config, request);

        long aspectNs = System.nanoTime() - aspectStart;
        metricsService.recordAspectLatency(aspectNs, endpointTag);

        if (!result.allowed()) {
            log.info("[FluxGuard] REJECTED key={} retryAfterMs={}", redisKey, result.retryAfterMs());
            throw new RateLimitExceededException(
                    result.retryAfterMs(), result.algorithm(), result.redisKey());
        }

        // ── Proceed to controller ────────────────────────────────────────────
        return pjp.proceed();
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private HttpServletRequest currentRequest() {
        ServletRequestAttributes attrs =
                (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
        return attrs.getRequest();
    }
}
