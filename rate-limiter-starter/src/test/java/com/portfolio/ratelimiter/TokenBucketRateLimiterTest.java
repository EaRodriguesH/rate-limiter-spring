package com.portfolio.ratelimiter;

import com.portfolio.ratelimiter.core.RateLimitDecision;
import com.portfolio.ratelimiter.core.TokenBucketRateLimiter;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class TokenBucketRateLimiterTest {

    @Test
    void shouldAllowUpToCapacityAndRejectWithRetryAfter() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                3, 3, Duration.ofSeconds(30), Duration.ofMinutes(5), 100, clock);

        assertThat(limiter.tryConsume("client-a").allowed()).isTrue();
        assertThat(limiter.tryConsume("client-a").remainingTokens()).isEqualTo(1);
        assertThat(limiter.tryConsume("client-a").remainingTokens()).isZero();

        RateLimitDecision blocked = limiter.tryConsume("client-a");
        assertThat(blocked.allowed()).isFalse();
        assertThat(blocked.remainingTokens()).isZero();
        assertThat(blocked.retryAfterSeconds()).isEqualTo(10L);
    }

    @Test
    void shouldRefillTokensDeterministicallyUsingInjectableClock() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                2, 2, Duration.ofSeconds(10), Duration.ofMinutes(5), 100, clock);

        assertThat(limiter.tryConsume("client-a").allowed()).isTrue();
        assertThat(limiter.tryConsume("client-a").allowed()).isTrue();
        assertThat(limiter.tryConsume("client-a").allowed()).isFalse();

        // After 4s, not enough for 1 token (5s per token)
        clock.advance(Duration.ofSeconds(4));
        RateLimitDecision stillBlocked = limiter.tryConsume("client-a");
        assertThat(stillBlocked.allowed()).isFalse();
        assertThat(stillBlocked.retryAfterSeconds()).isEqualTo(1L);

        // After +1s (total 5s), 1 token refilled
        clock.advance(Duration.ofSeconds(1));
        assertThat(limiter.tryConsume("client-a").allowed()).isTrue();
        assertThat(limiter.tryConsume("client-a").allowed()).isFalse();
    }

    @Test
    void shouldIsolateLimitsPerKey() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                1, 1, Duration.ofSeconds(60), Duration.ofMinutes(5), 100, clock);

        assertThat(limiter.tryConsume("client-a").allowed()).isTrue();
        assertThat(limiter.tryConsume("client-a").allowed()).isFalse();
        assertThat(limiter.tryConsume("client-b").allowed()).isTrue();
    }

    @Test
    void shouldExpireIdleKeysAfterTtl() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                1, 1, Duration.ofMinutes(1), Duration.ofMinutes(2), 100, clock);

        assertThat(limiter.tryConsume("idle-client").allowed()).isTrue();
        assertThat(limiter.tryConsume("idle-client").allowed()).isFalse();
        assertThat(limiter.activeKeyCount()).isEqualTo(1);

        clock.advance(Duration.ofMinutes(3));
        assertThat(limiter.evictExpired()).isEqualTo(1);
        assertThat(limiter.activeKeyCount()).isZero();

        // Returning after idle expiration gets a fresh bucket
        assertThat(limiter.tryConsume("idle-client").allowed()).isTrue();
    }

    @Test
    void shouldFailClosedWhenMaxKeysReachedWithoutResettingBlockedKeys() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
        int maxKeys = 20;
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                2, 2, Duration.ofMinutes(1), Duration.ofMinutes(5), maxKeys, clock);

        // Exhaust victim key so it is blocked
        assertThat(limiter.tryConsume("victim-ip").allowed()).isTrue();
        assertThat(limiter.tryConsume("victim-ip").allowed()).isTrue();
        assertThat(limiter.tryConsume("victim-ip").allowed()).isFalse();

        // Flood with 300 invented keys -> memory stays <= maxKeys, excess unseen keys are rejected
        for (int i = 0; i < 300; i++) {
            clock.advance(Duration.ofMillis(10));
            limiter.tryConsume("random-key-" + i);
            assertThat(limiter.activeKeyCount()).isLessThanOrEqualTo(maxKeys);
        }

        // Victim MUST STILL be blocked (was not evicted to reset quota)
        assertThat(limiter.tryConsume("victim-ip").allowed()).isFalse();
    }

    @Test
    void shouldRejectInvalidDurationsAndIdleTtlShorterThanRefillPeriod() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new TokenBucketRateLimiter(
                        3, 3, Duration.ofSeconds(30), Duration.ofSeconds(1), 100, clock))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("idleTtl");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new TokenBucketRateLimiter(
                        3, 3, Duration.ofDays(999_999_999L), Duration.ofDays(999_999_999L), 100, clock))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("refillPeriod");
    }

    @Test
    void shouldEnforceExactCapacityUnderConcurrentRequests() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
        int capacity = 7;
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                capacity, capacity, Duration.ofMinutes(1), Duration.ofMinutes(5), 100, clock);

        int threads = 50;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return limiter.tryConsume("hot-key").allowed();
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            long allowedCount = 0;
            for (Future<Boolean> f : futures) {
                if (f.get(10, TimeUnit.SECONDS)) {
                    allowedCount++;
                }
            }
            assertThat(allowedCount).isEqualTo(capacity);
        } finally {
            pool.shutdownNow();
        }
    }
}
