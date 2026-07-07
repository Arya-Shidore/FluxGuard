package com.fluxguard.controller;

import com.fluxguard.annotation.Algorithm;
import com.fluxguard.annotation.KeyStrategy;
import com.fluxguard.annotation.RateLimit;
import com.fluxguard.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Demo controller showcasing all rate-limiting configurations.
 *
 * <h3>Endpoints</h3>
 * <table border="1">
 *   <tr><th>Path</th><th>Algorithm</th><th>Key</th><th>Limit</th></tr>
 *   <tr><td>/api/v1/demo</td><td>Token Bucket</td><td>X-User-Id</td><td>10 req/s burst 20</td></tr>
 *   <tr><td>/api/v1/search</td><td>Sliding Window</td><td>IP</td><td>30 req / 60s</td></tr>
 *   <tr><td>/api/v1/premium</td><td>Token Bucket</td><td>X-Api-Key</td><td>50 req/s burst 200</td></tr>
 *   <tr><td>/api/v1/public</td><td>Sliding Window</td><td>IP</td><td>5 req / 10s (demo)</td></tr>
 * </table>
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Demo API", description = "Sample rate-limited endpoints for FluxGuard demonstration")
public class DemoApiController {

    private static final Logger log = LoggerFactory.getLogger(DemoApiController.class);

    // ── Token Bucket — per user ──────────────────────────────────────────────

    @Operation(
        summary = "General data endpoint (Token Bucket, per User ID)",
        description = "Rate limited to 20 burst / 10 tokens per second per X-User-Id header"
    )
    @RateLimit(
        algorithm   = Algorithm.TOKEN_BUCKET,
        capacity    = 20,
        refillRate  = 10,
        keyStrategy = KeyStrategy.USER_ID,
        keyPrefix   = "demo"
    )
    @GetMapping("/demo")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getDemo(
            @RequestHeader(value = "X-User-Id", defaultValue = "anonymous") String userId) {

        Map<String, Object> payload = Map.of(
            "userId",    userId,
            "message",   "FluxGuard — Token Bucket passed ✓",
            "algorithm", "TOKEN_BUCKET",
            "timestamp", Instant.now().toString(),
            "data",      generateSampleData()
        );
        return ResponseEntity.ok(ApiResponse.ok("Request allowed", payload));
    }

    // ── Sliding Window — per IP ──────────────────────────────────────────────

    @Operation(
        summary = "Search endpoint (Sliding Window, per IP)",
        description = "Rate limited to 30 requests per 60-second sliding window per client IP"
    )
    @RateLimit(
        algorithm   = Algorithm.SLIDING_WINDOW,
        limit       = 30,
        window      = 60,
        keyStrategy = KeyStrategy.IP_ADDRESS,
        keyPrefix   = "search"
    )
    @GetMapping("/search")
    public ResponseEntity<ApiResponse<Map<String, Object>>> search(
            @RequestParam(defaultValue = "fluxguard") String q) {

        Map<String, Object> payload = Map.of(
            "query",     q,
            "results",   generateSearchResults(q),
            "algorithm", "SLIDING_WINDOW",
            "timestamp", Instant.now().toString()
        );
        return ResponseEntity.ok(ApiResponse.ok("Search results", payload));
    }

    // ── Token Bucket — per API key (premium) ────────────────────────────────

    @Operation(
        summary = "Premium endpoint (Token Bucket, per API Key)",
        description = "High-throughput endpoint — 200 burst / 50 tokens per second per X-Api-Key"
    )
    @RateLimit(
        algorithm   = Algorithm.TOKEN_BUCKET,
        capacity    = 200,
        refillRate  = 50,
        keyStrategy = KeyStrategy.API_KEY,
        keyPrefix   = "premium"
    )
    @GetMapping("/premium")
    public ResponseEntity<ApiResponse<Map<String, Object>>> premium(
            @RequestHeader(value = "X-Api-Key", defaultValue = "free-tier") String apiKey) {

        Map<String, Object> payload = Map.of(
            "tier",      "PREMIUM",
            "apiKey",    maskApiKey(apiKey),
            "algorithm", "TOKEN_BUCKET",
            "message",   "High-throughput access granted ✓",
            "timestamp", Instant.now().toString()
        );
        return ResponseEntity.ok(ApiResponse.ok("Premium access granted", payload));
    }

    // ── Sliding Window — tight limit (easy to trigger 429s for demo) ─────────

    @Operation(
        summary = "Public endpoint (Sliding Window, very tight — for demo)",
        description = "Only 5 requests per 10s per IP — easy to trigger 429 for demonstration"
    )
    @RateLimit(
        algorithm   = Algorithm.SLIDING_WINDOW,
        limit       = 5,
        window      = 10,
        keyStrategy = KeyStrategy.IP_ADDRESS,
        keyPrefix   = "public"
    )
    @GetMapping("/public")
    public ResponseEntity<ApiResponse<Map<String, Object>>> publicEndpoint() {
        Map<String, Object> payload = Map.of(
            "message",   "Public access — 5 req / 10s sliding window",
            "algorithm", "SLIDING_WINDOW",
            "timestamp", Instant.now().toString()
        );
        return ResponseEntity.ok(ApiResponse.ok("OK", payload));
    }

    // ── POST (Token Bucket, per user) ────────────────────────────────────────

    @Operation(
        summary = "Write endpoint (Token Bucket, per User ID)",
        description = "Simulates a write operation — 5 burst / 2 tokens per second"
    )
    @RateLimit(
        algorithm   = Algorithm.TOKEN_BUCKET,
        capacity    = 5,
        refillRate  = 2,
        keyStrategy = KeyStrategy.USER_ID,
        keyPrefix   = "write"
    )
    @PostMapping("/data")
    public ResponseEntity<ApiResponse<Map<String, Object>>> writeData(
            @RequestHeader(value = "X-User-Id", defaultValue = "anonymous") String userId,
            @RequestBody(required = false) Map<String, Object> body) {

        Map<String, Object> payload = Map.of(
            "userId",    userId,
            "written",   true,
            "algorithm", "TOKEN_BUCKET",
            "timestamp", Instant.now().toString()
        );
        return ResponseEntity.ok(ApiResponse.ok("Data written", payload));
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private Map<String, Object> generateSampleData() {
        return Map.of(
            "value",   ThreadLocalRandom.current().nextInt(1, 10_000),
            "latency", ThreadLocalRandom.current().nextInt(1, 50) + "ms"
        );
    }

    private Object generateSearchResults(String q) {
        return Map.of(
            "hits",    ThreadLocalRandom.current().nextInt(0, 500),
            "query",   q,
            "took_ms", ThreadLocalRandom.current().nextInt(1, 30)
        );
    }

    private String maskApiKey(String key) {
        if (key.length() <= 8) return "****";
        return key.substring(0, 4) + "****" + key.substring(key.length() - 4);
    }
}
