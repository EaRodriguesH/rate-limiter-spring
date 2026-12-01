package com.portfolio.ratelimiter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.ratelimiter.autoconfigure.RateLimiterAutoConfiguration;
import com.portfolio.ratelimiter.core.RateLimiter;
import com.portfolio.ratelimiter.web.RateLimitKeyResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimiterAutoConfigurationTest {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(RateLimiterAutoConfiguration.class))
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    void shouldAutoConfigureBeansByDefault() {
        contextRunner
                .withPropertyValues("rate-limiter.capacity=5", "rate-limiter.refill-tokens=5")
                .run(context -> {
                    assertThat(context).hasSingleBean(RateLimiter.class);
                    assertThat(context).hasSingleBean(RateLimitKeyResolver.class);
                    assertThat(context).hasBean("rateLimitFilterRegistration");
                });
    }

    @Test
    void shouldBackOffWhenDisabledViaProperty() {
        contextRunner
                .withPropertyValues("rate-limiter.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(RateLimiter.class);
                    assertThat(context).doesNotHaveBean("rateLimitFilterRegistration");
                });
    }

    @Test
    void shouldAllowCustomKeyResolverBeanOverride() {
        RateLimitKeyResolver customResolver = request -> "custom-tenant";
        contextRunner
                .withBean(RateLimitKeyResolver.class, () -> customResolver)
                .run(context -> {
                    assertThat(context).hasSingleBean(RateLimitKeyResolver.class);
                    assertThat(context.getBean(RateLimitKeyResolver.class)).isSameAs(customResolver);
                });
    }
}
