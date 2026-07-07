package com.fluxguard.dto;

import com.fluxguard.annotation.Algorithm;
import com.fluxguard.annotation.KeyStrategy;

/**
 * Runtime configuration snapshot for a single rate-limit evaluation.
 * Constructed from the {@code @RateLimit} annotation and the resolved key.
 */
public class RateLimitConfig {

    private Algorithm algorithm;
    private int capacity;
    private int refillRate;
    private int limit;
    private int windowSeconds;
    private KeyStrategy keyStrategy;
    private String resolvedKey;

    private RateLimitConfig() {}

    public Algorithm   getAlgorithm()   { return algorithm; }
    public int         getCapacity()     { return capacity; }
    public int         getRefillRate()   { return refillRate; }
    public int         getLimit()        { return limit; }
    public int         getWindowSeconds(){ return windowSeconds; }
    public KeyStrategy getKeyStrategy()  { return keyStrategy; }
    public String      getResolvedKey()  { return resolvedKey; }

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final RateLimitConfig cfg = new RateLimitConfig();

        public Builder algorithm(Algorithm v)    { cfg.algorithm    = v; return this; }
        public Builder capacity(int v)           { cfg.capacity     = v; return this; }
        public Builder refillRate(int v)         { cfg.refillRate   = v; return this; }
        public Builder limit(int v)              { cfg.limit        = v; return this; }
        public Builder windowSeconds(int v)      { cfg.windowSeconds= v; return this; }
        public Builder keyStrategy(KeyStrategy v){ cfg.keyStrategy  = v; return this; }
        public Builder resolvedKey(String v)     { cfg.resolvedKey  = v; return this; }

        public RateLimitConfig build() { return cfg; }
    }
}
