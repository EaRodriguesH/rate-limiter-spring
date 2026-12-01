package com.portfolio.ratelimiter.core;

public interface RateLimiter {

    RateLimitDecision tryConsume(String key);

    int activeKeyCount();

    int evictExpired();
}
