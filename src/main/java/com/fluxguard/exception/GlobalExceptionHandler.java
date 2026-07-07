package com.fluxguard.exception;

import com.fluxguard.dto.ApiResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

/**
 * Converts {@link RateLimitExceededException} into RFC 6585 compliant HTTP 429 responses.
 *
 * <h3>Response headers added:</h3>
 * <ul>
 *   <li>{@code X-RateLimit-Remaining} — 0 (exhausted)</li>
 *   <li>{@code Retry-After}           — seconds until client may retry</li>
 *   <li>{@code X-RateLimit-Algorithm} — which algorithm fired</li>
 * </ul>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<ApiResponse<Map<String, Object>>> handleRateLimitExceeded(
            RateLimitExceededException ex) {

        log.warn("[FluxGuard] 429 — key={} retryAfterSec={} algo={}",
                ex.getRedisKey(), ex.retryAfterSeconds(), ex.getAlgorithm());

        HttpHeaders headers = new HttpHeaders();
        headers.set("X-RateLimit-Remaining", "0");
        headers.set("Retry-After",           String.valueOf(ex.retryAfterSeconds()));
        headers.set("X-RateLimit-Algorithm", ex.getAlgorithm().name());

        Map<String, Object> detail = Map.of(
                "retryAfterSeconds", ex.retryAfterSeconds(),
                "algorithm",         ex.getAlgorithm().name(),
                "key",               ex.getRedisKey()
        );

        ApiResponse<Map<String, Object>> body = ApiResponse.<Map<String, Object>>builder()
                .success(false)
                .message("Rate limit exceeded. Please retry after " +
                         ex.retryAfterSeconds() + " second(s).")
                .data(detail)
                .build();

        return ResponseEntity
                .status(HttpStatus.TOO_MANY_REQUESTS)
                .headers(headers)
                .body(body);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleGeneric(Exception ex) {
        log.error("[FluxGuard] Unhandled exception", ex);
        return ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("An internal error occurred: " + ex.getMessage()));
    }
}
