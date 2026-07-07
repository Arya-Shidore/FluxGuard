package com.fluxguard.annotation;

/**
 * Strategy for deriving the rate-limit key from the incoming request.
 * <ul>
 *   <li>{@code USER_ID}   – {@code X-User-Id} header (preferred; survives proxies/NAT).</li>
 *   <li>{@code IP_ADDRESS} – {@code X-Forwarded-For} / remote address.</li>
 *   <li>{@code API_KEY}   – {@code X-Api-Key} header.</li>
 * </ul>
 */
public enum KeyStrategy {
    USER_ID,
    IP_ADDRESS,
    API_KEY
}
