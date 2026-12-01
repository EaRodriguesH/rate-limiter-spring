package com.portfolio.ratelimiter.web;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Resolves the rate-limit key from a configurable header (default {@code X-API-Key}),
 * falling back to {@link HttpServletRequest#getRemoteAddr()}.
 * Does not blindly trust {@code X-Forwarded-For} to avoid header spoofing.
 */
public class DefaultRateLimitKeyResolver implements RateLimitKeyResolver {

    private static final int MAX_KEY_LENGTH = 128;

    private final String headerName;

    public DefaultRateLimitKeyResolver(String headerName) {
        this.headerName = headerName;
    }

    @Override
    public String resolveKey(HttpServletRequest request) {
        String headerValue = headerName == null ? null : request.getHeader(headerName);
        if (headerValue != null && !headerValue.isBlank()) {
            String trimmed = headerValue.trim();
            return "key:" + (trimmed.length() <= MAX_KEY_LENGTH ? trimmed : trimmed.substring(0, MAX_KEY_LENGTH));
        }
        String remoteAddr = request.getRemoteAddr();
        return "ip:" + (remoteAddr == null || remoteAddr.isBlank() ? "unknown" : remoteAddr);
    }
}
