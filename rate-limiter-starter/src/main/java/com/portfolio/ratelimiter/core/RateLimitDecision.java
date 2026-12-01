package com.portfolio.ratelimiter.core;

public record RateLimitDecision(
        boolean allowed,
        long limit,
        long remainingTokens,
        long retryAfterSeconds
) {
    public static RateLimitDecision allow(long limit, long remainingTokens) {
        return new RateLimitDecision(true, limit, remainingTokens, 0L);
    }

    public static RateLimitDecision reject(long limit, long retryAfterSeconds) {
        return new RateLimitDecision(false, limit, 0L, Math.max(1L, retryAfterSeconds));
    }
}
