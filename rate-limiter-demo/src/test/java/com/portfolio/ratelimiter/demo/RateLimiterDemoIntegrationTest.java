package com.portfolio.ratelimiter.demo;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class RateLimiterDemoIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void shouldAllowUpToLimitAndReturn429WithRetryAfterPerKey() throws Exception {
        String keyA = "demo-key-a";
        String keyB = "demo-key-b";

        // Capacity is 3 in application.yml
        for (int remaining = 2; remaining >= 0; remaining--) {
            mockMvc.perform(get("/api/v1/echo").header("X-API-Key", keyA))
                    .andExpect(status().isOk())
                    .andExpect(header().string("X-RateLimit-Limit", "3"))
                    .andExpect(header().string("X-RateLimit-Remaining", String.valueOf(remaining)))
                    .andExpect(jsonPath("$.message").value("hello"));
        }

        // 4th request for keyA -> 429 Too Many Requests with Retry-After and ProblemDetail
        mockMvc.perform(get("/api/v1/echo").header("X-API-Key", keyA))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(header().string("X-RateLimit-Limit", "3"))
                .andExpect(header().string("X-RateLimit-Remaining", "0"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Too Many Requests"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.retryAfterSeconds").isNumber());

        // keyB is independent and still allowed
        mockMvc.perform(get("/api/v1/echo").header("X-API-Key", keyB))
                .andExpect(status().isOk())
                .andExpect(header().string("X-RateLimit-Remaining", "2"));
    }

    @Test
    void shouldBypassExcludedHealthPath() throws Exception {
        String key = "health-check-key";
        for (int i = 0; i < 6; i++) {
            mockMvc.perform(get("/health").header("X-API-Key", key))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"));
        }
    }

    @Test
    void shouldReturnProblemDetailForClientMethodNotAllowed() throws Exception {
        mockMvc.perform(delete("/api/v1/echo").header("X-API-Key", "method-test-key"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(405));
    }
}
