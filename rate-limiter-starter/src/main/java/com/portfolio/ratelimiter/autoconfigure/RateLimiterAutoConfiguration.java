package com.portfolio.ratelimiter.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.ratelimiter.core.RateLimiter;
import com.portfolio.ratelimiter.core.TokenBucketRateLimiter;
import com.portfolio.ratelimiter.web.DefaultRateLimitKeyResolver;
import com.portfolio.ratelimiter.web.RateLimitFilter;
import com.portfolio.ratelimiter.web.RateLimitKeyResolver;
import jakarta.servlet.Filter;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

import java.time.Clock;

@AutoConfiguration
@EnableConfigurationProperties(RateLimiterProperties.class)
@ConditionalOnProperty(prefix = "rate-limiter", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RateLimiterAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public Clock rateLimiterClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean
    public RateLimiter rateLimiter(RateLimiterProperties properties, Clock clock) {
        return new TokenBucketRateLimiter(
                properties.getCapacity(),
                properties.getRefillTokens(),
                properties.getRefillPeriod(),
                properties.getIdleTtl(),
                properties.getMaxKeys(),
                clock);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnClass({Filter.class, OncePerRequestFilter.class, ObjectMapper.class})
    static class ServletWebRateLimiterConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public RateLimitKeyResolver rateLimitKeyResolver(RateLimiterProperties properties) {
            return new DefaultRateLimitKeyResolver(properties.getKeyStrategy(), properties.getKeyHeader());
        }

        @Bean
        @ConditionalOnMissingBean(name = "rateLimitFilterRegistration")
        public FilterRegistrationBean<RateLimitFilter> rateLimitFilterRegistration(
                RateLimiter rateLimiter,
                RateLimitKeyResolver keyResolver,
                RateLimiterProperties properties,
                ObjectMapper objectMapper) {
            RateLimitFilter filter = new RateLimitFilter(
                    rateLimiter,
                    keyResolver,
                    properties.getExcludePaths(),
                    objectMapper);
            FilterRegistrationBean<RateLimitFilter> registration = new FilterRegistrationBean<>(filter);
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
            return registration;
        }
    }
}
