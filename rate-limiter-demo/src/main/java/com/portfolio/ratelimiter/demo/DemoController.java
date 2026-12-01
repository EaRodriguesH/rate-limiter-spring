package com.portfolio.ratelimiter.demo;

import com.portfolio.ratelimiter.core.RateLimiter;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

@RestController
public class DemoController {

    private final RateLimiter rateLimiter;

    public DemoController(RateLimiter rateLimiter) {
        this.rateLimiter = rateLimiter;
    }

    @GetMapping("/api/v1/echo")
    public Map<String, Object> echo(@RequestParam(defaultValue = "hello") String message) {
        return Map.of(
                "message", message,
                "activeKeys", rateLimiter.activeKeyCount(),
                "timestamp", Instant.now().toString());
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "UP");
    }
}
