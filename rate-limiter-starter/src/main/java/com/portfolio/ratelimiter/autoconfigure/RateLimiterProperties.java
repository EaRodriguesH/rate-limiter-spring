package com.portfolio.ratelimiter.autoconfigure;

import com.portfolio.ratelimiter.core.TokenBucketRateLimiter;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@Validated
@ConfigurationProperties(prefix = "rate-limiter")
public class RateLimiterProperties {

    public enum KeyStrategy {
        IP,
        HEADER
    }

    private boolean enabled = true;

    @Min(1)
    private long capacity = 10;

    @Min(1)
    private long refillTokens = 10;

    @NotNull
    private Duration refillPeriod = Duration.ofMinutes(1);

    @NotNull
    private Duration idleTtl = Duration.ofMinutes(10);

    @Min(1)
    private int maxKeys = 10_000;

    @NotNull
    private KeyStrategy keyStrategy = KeyStrategy.IP;

    @NotBlank
    private String keyHeader = "X-API-Key";

    private List<String> excludePaths = new ArrayList<>(List.of("/health", "/actuator/health"));

    @AssertTrue(message = "refillPeriod must be positive and at most 365 days")
    public boolean isRefillPeriodValid() {
        return refillPeriod != null
                && !refillPeriod.isZero()
                && !refillPeriod.isNegative()
                && refillPeriod.compareTo(TokenBucketRateLimiter.MAX_REFILL_PERIOD) <= 0;
    }

    @AssertTrue(message = "idleTtl must be positive and >= refillPeriod")
    public boolean isIdleTtlValid() {
        return idleTtl != null
                && !idleTtl.isZero()
                && !idleTtl.isNegative()
                && refillPeriod != null
                && idleTtl.compareTo(refillPeriod) >= 0;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getCapacity() {
        return capacity;
    }

    public void setCapacity(long capacity) {
        this.capacity = capacity;
    }

    public long getRefillTokens() {
        return refillTokens;
    }

    public void setRefillTokens(long refillTokens) {
        this.refillTokens = refillTokens;
    }

    public Duration getRefillPeriod() {
        return refillPeriod;
    }

    public void setRefillPeriod(Duration refillPeriod) {
        this.refillPeriod = refillPeriod;
    }

    public Duration getIdleTtl() {
        return idleTtl;
    }

    public void setIdleTtl(Duration idleTtl) {
        this.idleTtl = idleTtl;
    }

    public int getMaxKeys() {
        return maxKeys;
    }

    public void setMaxKeys(int maxKeys) {
        this.maxKeys = maxKeys;
    }

    public KeyStrategy getKeyStrategy() {
        return keyStrategy;
    }

    public void setKeyStrategy(KeyStrategy keyStrategy) {
        this.keyStrategy = keyStrategy;
    }

    public String getKeyHeader() {
        return keyHeader;
    }

    public void setKeyHeader(String keyHeader) {
        this.keyHeader = keyHeader;
    }

    public List<String> getExcludePaths() {
        return excludePaths;
    }

    public void setExcludePaths(List<String> excludePaths) {
        this.excludePaths = excludePaths == null ? new ArrayList<>() : new ArrayList<>(excludePaths);
    }
}
