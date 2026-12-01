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
    void shouldEnforceLimitPerIpAndIgnoreArbitraryApiKeyHeaderByDefault() throws Exception {
        String clientIpA = "198.51.100.10";
        String clientIpB = "198.51.100.11";

        // Capacity is 3 in application.yml; rotating X-API-Key from same IP MUST NOT bypass the limit
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(get("/api/v1/echo")
                            .header("X-API-Key", "invented-key-" + i)
                            .with(req -> {
                                req.setRemoteAddr(clientIpA);
                                return req;
                            }))
                    .andExpect(status().isOk())
                    .andExpect(header().string("X-RateLimit-Limit", "3"))
                    .andExpect(header().string("X-RateLimit-Remaining", String.valueOf(2 - i)))
                    .andExpect(jsonPath("$.message").value("hello"));
        }

        // 4th request from same IP with a brand-new X-API-Key -> 429 Too Many Requests
        mockMvc.perform(get("/api/v1/echo")
                        .header("X-API-Key", "invented-key-bypass-attempt")
                        .with(req -> {
                            req.setRemoteAddr(clientIpA);
                            return req;
                        }))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(header().string("X-RateLimit-Limit", "3"))
                .andExpect(header().string("X-RateLimit-Remaining", "0"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Too Many Requests"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.retryAfterSeconds").isNumber());

        // Different IP is independent and still allowed
        mockMvc.perform(get("/api/v1/echo")
                        .with(req -> {
                            req.setRemoteAddr(clientIpB);
                            return req;
                        }))
                .andExpect(status().isOk())
                .andExpect(header().string("X-RateLimit-Remaining", "2"));
    }

    @Test
    void shouldBypassExcludedHealthPathEvenWithContextPath() throws Exception {
        for (int i = 0; i < 6; i++) {
            mockMvc.perform(get("/app/health")
                            .contextPath("/app")
                            .with(req -> {
                                req.setRemoteAddr("198.51.100.20");
                                return req;
                            }))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"));
        }
    }

    @Test
    void shouldReturnProblemDetailForClientMethodNotAllowed() throws Exception {
        mockMvc.perform(delete("/api/v1/echo")
                        .with(req -> {
                            req.setRemoteAddr("198.51.100.30");
                            return req;
                        }))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(405));
    }
}
