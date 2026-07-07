package com.fluxguard.annotation;

import java.lang.annotation.*;

/**
 * Declarative rate-limiting annotation for Spring MVC controller methods.
 *
 * <pre>{@code
 * @RateLimit(
 *     algorithm   = Algorithm.TOKEN_BUCKET,
 *     capacity    = 100,
 *     refillRate  = 10,          // tokens / second
 *     keyStrategy = KeyStrategy.USER_ID
 * )
 * @GetMapping("/api/data")
 * public ResponseEntity<?> getData() { ... }
 * }</pre>
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RateLimit {

    /** Algorithm to use. Default: TOKEN_BUCKET. */
    Algorithm algorithm() default Algorithm.TOKEN_BUCKET;

    // ── Token Bucket parameters ──────────────────────────────────────────────

    /** Max token capacity (= burst ceiling). */
    int capacity() default 100;

    /** Tokens added per second (refill rate). */
    int refillRate() default 10;

    // ── Sliding Window parameters ────────────────────────────────────────────

    /** Max allowed requests within the window. */
    int limit() default 100;

    /** Window size in seconds. */
    int window() default 60;

    // ── Key resolution ───────────────────────────────────────────────────────

    /** How to derive the rate-limit identity from the request. */
    KeyStrategy keyStrategy() default KeyStrategy.USER_ID;

    /**
     * Optional custom key prefix. If empty, the method signature
     * ({@code ClassName#methodName}) is used automatically.
     */
    String keyPrefix() default "";
}
