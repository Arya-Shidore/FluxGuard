package com.fluxguard.annotation;

/**
 * Rate-limiting algorithm to apply.
 * <ul>
 *   <li>{@code TOKEN_BUCKET}   – Supports burst traffic; refills at a steady rate.</li>
 *   <li>{@code SLIDING_WINDOW} – Precise per-window counting; no boundary spikes.</li>
 * </ul>
 */
public enum Algorithm {
    /** Refillable token bucket stored as Redis Hash (HMSET). */
    TOKEN_BUCKET,

    /** Sliding-window log stored as Redis Sorted Set (ZSET). */
    SLIDING_WINDOW
}
