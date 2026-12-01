package com.portfolio.ratelimiter.web;

import jakarta.servlet.http.HttpServletRequest;

@FunctionalInterface
public interface RateLimitKeyResolver {

    String resolveKey(HttpServletRequest request);
}
