package com.fluxguard.controller;

import com.fluxguard.dto.ApiResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Admin controller for inspecting and managing rate-limit state.
 * Not rate-limited itself — in production, protect with an auth layer.
 */
@RestController
@RequestMapping("/admin")
public class AdminController {

    private static final Logger log = LoggerFactory.getLogger(AdminController.class);

    private static final String KEY_PATTERN_TB = "fg:tb:*";
    private static final String KEY_PATTERN_SW = "fg:sw:*";

    private final RedisTemplate<String, Object> redisTemplate;

    @Autowired
    public AdminController(RedisTemplate<String, Object> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    // ── List all active rate-limit keys ─────────────────────────────────────

    @GetMapping("/rate-limits")
    public ResponseEntity<ApiResponse<Map<String, Object>>> listAllKeys() {
        Set<String> tbKeys = redisTemplate.keys(KEY_PATTERN_TB);
        Set<String> swKeys = redisTemplate.keys(KEY_PATTERN_SW);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("tokenBucketKeys",   tbKeys != null ? tbKeys.size() : 0);
        result.put("slidingWindowKeys", swKeys != null ? swKeys.size() : 0);
        result.put("totalKeys",         (tbKeys != null ? tbKeys.size() : 0) +
                                        (swKeys != null ? swKeys.size() : 0));
        result.put("tokenBucketList",   tbKeys);
        result.put("slidingWindowList", swKeys);
        result.put("timestamp",         Instant.now().toString());

        return ResponseEntity.ok(ApiResponse.ok("Active rate-limit keys", result));
    }

    // ── Inspect one user ─────────────────────────────────────────────────────

    @GetMapping("/rate-limits/user/{userId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getUserState(
            @PathVariable String userId) {

        Map<String, Object> state = new LinkedHashMap<>();
        state.put("userId",    userId);
        state.put("timestamp", Instant.now().toString());

        Set<String> tbKeys = redisTemplate.keys("fg:tb:" + userId + ":*");
        if (tbKeys != null) {
            List<Map<String, Object>> tbStates = new ArrayList<>();
            for (String key : tbKeys) {
                Map<Object, Object> hash = redisTemplate.opsForHash().entries(key);
                Long ttl = redisTemplate.getExpire(key, TimeUnit.SECONDS);
                tbStates.add(Map.of(
                    "key",     key,
                    "tokens",  hash.getOrDefault("tokens", "N/A"),
                    "ttlSecs", ttl != null ? ttl : -1
                ));
            }
            state.put("tokenBucket", tbStates);
        }

        Set<String> swKeys = redisTemplate.keys("fg:sw:" + userId + ":*");
        if (swKeys != null) {
            List<Map<String, Object>> swStates = new ArrayList<>();
            for (String key : swKeys) {
                Long count = redisTemplate.opsForZSet().zCard(key);
                Long ttl   = redisTemplate.getExpire(key, TimeUnit.SECONDS);
                swStates.add(Map.of(
                    "key",          key,
                    "requestCount", count != null ? count : 0,
                    "ttlSecs",      ttl != null ? ttl : -1
                ));
            }
            state.put("slidingWindow", swStates);
        }

        return ResponseEntity.ok(ApiResponse.ok("Rate-limit state for user: " + userId, state));
    }

    // ── Reset one user ───────────────────────────────────────────────────────

    @DeleteMapping("/rate-limits/user/{userId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> resetUser(
            @PathVariable String userId) {

        Set<String> tbKeys = redisTemplate.keys("fg:tb:" + userId + ":*");
        Set<String> swKeys = redisTemplate.keys("fg:sw:" + userId + ":*");

        long deleted = 0;
        if (tbKeys != null && !tbKeys.isEmpty()) {
            Long d = redisTemplate.delete(tbKeys);
            deleted += d != null ? d : 0;
        }
        if (swKeys != null && !swKeys.isEmpty()) {
            Long d = redisTemplate.delete(swKeys);
            deleted += d != null ? d : 0;
        }

        log.info("[FluxGuard Admin] Reset {} keys for user={}", deleted, userId);

        Map<String, Object> result = Map.of(
            "userId",      userId,
            "keysDeleted", deleted,
            "timestamp",   Instant.now().toString()
        );
        return ResponseEntity.ok(ApiResponse.ok("Rate limits reset for user: " + userId, result));
    }

    // ── Flush ALL rate-limit keys ─────────────────────────────────────────────

    @DeleteMapping("/rate-limits/all")
    public ResponseEntity<ApiResponse<Map<String, Object>>> flushAll() {
        Set<String> tbKeys = redisTemplate.keys(KEY_PATTERN_TB);
        Set<String> swKeys = redisTemplate.keys(KEY_PATTERN_SW);

        long deleted = 0;
        if (tbKeys != null && !tbKeys.isEmpty()) deleted += Objects.requireNonNullElse(redisTemplate.delete(tbKeys), 0L);
        if (swKeys != null && !swKeys.isEmpty()) deleted += Objects.requireNonNullElse(redisTemplate.delete(swKeys), 0L);

        log.warn("[FluxGuard Admin] FLUSHED ALL {} rate-limit keys", deleted);

        return ResponseEntity.ok(ApiResponse.ok("All rate limits flushed",
                Map.of("keysDeleted", deleted, "timestamp", Instant.now().toString())));
    }

    // ── Info ──────────────────────────────────────────────────────────────────

    @GetMapping("/info")
    public ResponseEntity<ApiResponse<Map<String, Object>>> info() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("service",       "FluxGuard Distributed Rate Limiter");
        info.put("version",       "1.0.0");
        info.put("algorithms",    List.of("TOKEN_BUCKET", "SLIDING_WINDOW"));
        info.put("keyStrategies", List.of("USER_ID", "IP_ADDRESS", "API_KEY"));
        info.put("timestamp",     Instant.now().toString());
        return ResponseEntity.ok(ApiResponse.ok("FluxGuard info", info));
    }
}
