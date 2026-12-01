package com.portfolio.ratelimiter.demo;

import com.portfolio.ratelimiter.core.RateLimiter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

@RestController
public class DemoController {

    private final ObjectProvider<RateLimiter> rateLimiterProvider;

    public DemoController(ObjectProvider<RateLimiter> rateLimiterProvider) {
        this.rateLimiterProvider = rateLimiterProvider;
    }

    @GetMapping("/api/v1/echo")
    public Map<String, Object> echo(@RequestParam(defaultValue = "hello") String message) {
        RateLimiter limiter = rateLimiterProvider.getIfAvailable();
        return Map.of(
                "message", message,
                "rateLimiterEnabled", limiter != null,
                "activeKeys", limiter == null ? 0 : limiter.activeKeyCount(),
                "timestamp", Instant.now().toString());
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "UP");
    }
}
