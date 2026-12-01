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

    @Test
    void shouldNotRestoreFullQuotaEarlyWhenIdleTtlShorterThanFullRefill() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
        // capacity=10, 1 token per 2s (full refill = 20s), idleTtl=2s
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                10, 1, Duration.ofSeconds(2), Duration.ofSeconds(2), 100, clock);

        for (int i = 0; i < 10; i++) {
            assertThat(limiter.tryConsume("burst-client").allowed()).isTrue();
        }
        assertThat(limiter.tryConsume("burst-client").allowed()).isFalse();

        // After 2.6s (> idleTtl, but only 1 token refilled), ONLY 1 request must be allowed
        clock.advance(Duration.ofMillis(2600));
        assertThat(limiter.tryConsume("burst-client").allowed()).isTrue();
        assertThat(limiter.tryConsume("burst-client").allowed()).isFalse();
        // Bucket is not full yet, so evictExpired must not drop it
        assertThat(limiter.evictExpired()).isZero();

        // After 20s idle (bucket fully refilled AND idle >= idleTtl), evictExpired drops it cleanly
        clock.advance(Duration.ofSeconds(20));
        assertThat(limiter.evictExpired()).isEqualTo(1);
        assertThat(limiter.activeKeyCount()).isZero();
    }

    @Test
    void shouldNeverExceedMaxKeysUnderHighConcurrency() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
        int maxKeys = 10;
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                5, 5, Duration.ofMinutes(1), Duration.ofMinutes(5), maxKeys, clock);

        int threads = 64;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final int threadId = t;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    int observedMax = 0;
                    for (int k = 0; k < 10; k++) {
                        limiter.tryConsume("conc-key-" + threadId + "-" + k);
                        observedMax = Math.max(observedMax, limiter.activeKeyCount());
                    }
                    return observedMax;
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (Future<Integer> f : futures) {
                assertThat(f.get(15, TimeUnit.SECONDS)).isLessThanOrEqualTo(maxKeys);
            }
            assertThat(limiter.activeKeyCount()).isLessThanOrEqualTo(maxKeys);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void shouldReportAccurateRetryAfterWhenMapIsFull() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
        // refillPeriod=2s, idleTtl=60s, maxKeys=2
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                2, 2, Duration.ofSeconds(2), Duration.ofSeconds(60), 2, clock);

        assertThat(limiter.tryConsume("k1").allowed()).isTrue();
        assertThat(limiter.tryConsume("k2").allowed()).isTrue();

        // Map is full; neither k1 nor k2 expires for 60s
        RateLimitDecision rejected = limiter.tryConsume("k3");
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.retryAfterSeconds()).isGreaterThanOrEqualTo(59L);

        // After advancing by retryAfterSeconds, a slot opens and k3 is allowed
        clock.advance(Duration.ofSeconds(rejected.retryAfterSeconds()));
        assertThat(limiter.tryConsume("k3").allowed()).isTrue();
    }
}
