package com.fluxguard.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

/**
 * Standard API response envelope returned by all FluxGuard controllers.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ApiResponse<T> {

    private boolean success;
    private String message;
    private T data;
    private String timestamp;

    // ── Constructors ─────────────────────────────────────────────────────────

    private ApiResponse() {}

    private ApiResponse(boolean success, String message, T data) {
        this.success   = success;
        this.message   = message;
        this.data      = data;
        this.timestamp = Instant.now().toString();
    }

    // ── Static factories ─────────────────────────────────────────────────────

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, null, data);
    }

    public static <T> ApiResponse<T> ok(String message, T data) {
        return new ApiResponse<>(true, message, data);
    }

    public static <T> ApiResponse<T> error(String message) {
        return new ApiResponse<>(false, message, null);
    }

    /** Manual builder for use in exception handler. */
    public static <T> Builder<T> builder() {
        return new Builder<>();
    }

    public static class Builder<T> {
        private boolean success;
        private String message;
        private T data;

        public Builder<T> success(boolean success) { this.success = success; return this; }
        public Builder<T> message(String message)  { this.message = message; return this; }
        public Builder<T> data(T data)             { this.data    = data;    return this; }

        public ApiResponse<T> build() {
            return new ApiResponse<>(success, message, data);
        }
    }

    // ── Getters ──────────────────────────────────────────────────────────────

    public boolean isSuccess()  { return success; }
    public String getMessage()  { return message; }
    public T getData()          { return data; }
    public String getTimestamp(){ return timestamp; }
}
