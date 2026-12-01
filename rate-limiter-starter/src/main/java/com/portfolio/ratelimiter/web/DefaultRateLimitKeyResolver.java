package com.portfolio.ratelimiter.web;

import com.portfolio.ratelimiter.autoconfigure.RateLimiterProperties;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Resolves the rate-limit key using {@link HttpServletRequest#getRemoteAddr()} by default
 * ({@link RateLimiterProperties.KeyStrategy#IP}) so clients cannot bypass limits by sending
 * arbitrary headers. {@link RateLimiterProperties.KeyStrategy#HEADER} is opt-in and should only
 * be enabled when an upstream gateway or authentication filter validates the header.
 */
public class DefaultRateLimitKeyResolver implements RateLimitKeyResolver {

    private static final int MAX_KEY_LENGTH = 128;

    private final RateLimiterProperties.KeyStrategy strategy;
    private final String headerName;

    public DefaultRateLimitKeyResolver(RateLimiterProperties.KeyStrategy strategy, String headerName) {
        this.strategy = strategy == null ? RateLimiterProperties.KeyStrategy.IP : strategy;
        this.headerName = headerName;
    }

    @Override
    public String resolveKey(HttpServletRequest request) {
        if (strategy == RateLimiterProperties.KeyStrategy.HEADER && headerName != null) {
            String headerValue = request.getHeader(headerName);
            if (headerValue != null && !headerValue.isBlank()) {
                String trimmed = headerValue.trim();
                return "key:" + (trimmed.length() <= MAX_KEY_LENGTH ? trimmed : trimmed.substring(0, MAX_KEY_LENGTH));
            }
        }
        String remoteAddr = request.getRemoteAddr();
        return "ip:" + (remoteAddr == null || remoteAddr.isBlank() ? "unknown" : remoteAddr);
    }
}
