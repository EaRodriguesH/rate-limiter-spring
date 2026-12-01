package com.portfolio.ratelimiter.core;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Thread-safe in-memory token bucket rate limiter with injectable {@link Clock},
 * idle key expiration ({@code idleTtl}), and bounded memory ({@code maxKeys}).
 * When {@code maxKeys} is reached and no idle keys can be evicted, new unseen keys
 * are rejected (fail-closed) rather than evicting active/blocked keys.
 */
public class TokenBucketRateLimiter implements RateLimiter {

    public static final Duration MAX_REFILL_PERIOD = Duration.ofDays(365);

    private final long capacity;
    private final long refillTokens;
    private final long refillPeriodNanos;
    private final Duration idleTtl;
    private final int maxKeys;
    private final Clock clock;
    private final ConcurrentHashMap<String, BucketState> buckets = new ConcurrentHashMap<>();
    private final Object evictionLock = new Object();
    private volatile Instant lastFullEvictionSweep = Instant.EPOCH;

    public TokenBucketRateLimiter(
            long capacity,
            long refillTokens,
            Duration refillPeriod,
            Duration idleTtl,
            int maxKeys,
            Clock clock) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be >= 1");
        }
        if (refillTokens < 1) {
            throw new IllegalArgumentException("refillTokens must be >= 1");
        }
        if (refillPeriod == null || refillPeriod.isZero() || refillPeriod.isNegative()) {
            throw new IllegalArgumentException("refillPeriod must be positive");
        }
        if (refillPeriod.compareTo(MAX_REFILL_PERIOD) > 0) {
            throw new IllegalArgumentException("refillPeriod must not exceed " + MAX_REFILL_PERIOD.toDays() + " days");
        }
        if (idleTtl == null || idleTtl.isZero() || idleTtl.isNegative()) {
            throw new IllegalArgumentException("idleTtl must be positive");
        }
        if (idleTtl.compareTo(refillPeriod) < 0) {
            throw new IllegalArgumentException("idleTtl must be >= refillPeriod");
        }
        if (maxKeys < 1) {
            throw new IllegalArgumentException("maxKeys must be >= 1");
        }
        this.capacity = capacity;
        this.refillTokens = refillTokens;
        this.refillPeriodNanos = refillPeriod.toNanos();
        this.idleTtl = idleTtl;
        this.maxKeys = maxKeys;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public RateLimitDecision tryConsume(String rawKey) {
        String key = (rawKey == null || rawKey.isBlank()) ? "anonymous" : rawKey.trim();
        Instant now = Instant.now(clock);

        if (!buckets.containsKey(key) && !reserveSlotForNewKey(now)) {
            long retryAfter = Math.max(1L, (refillPeriodNanos + 999_999_999L) / 1_000_000_000L);
            return RateLimitDecision.reject(capacity, retryAfter);
        }

        AtomicReference<RateLimitDecision> decisionRef = new AtomicReference<>();
        buckets.compute(key, (k, existing) -> {
            BucketState state = existing;
            if (state == null) {
                if (buckets.size() >= maxKeys) {
                    long retryAfter = Math.max(1L, (refillPeriodNanos + 999_999_999L) / 1_000_000_000L);
                    decisionRef.set(RateLimitDecision.reject(capacity, retryAfter));
                    return null;
                }
                state = new BucketState(capacity, now, now);
            } else if (isExpired(state, now)) {
                state = new BucketState(capacity, now, now);
            } else {
                refill(state, now);
            }
            state.lastAccess = now;

            if (state.tokens >= 1) {
                state.tokens--;
                decisionRef.set(RateLimitDecision.allow(capacity, state.tokens));
            } else {
                long retryAfterSeconds = computeRetryAfterSeconds(state, now);
                decisionRef.set(RateLimitDecision.reject(capacity, retryAfterSeconds));
            }
            return state;
        });

        return decisionRef.get();
    }

    @Override
    public int activeKeyCount() {
        return buckets.size();
    }

    @Override
    public int evictExpired() {
        return evictExpired(Instant.now(clock));
    }

    private boolean reserveSlotForNewKey(Instant now) {
        if (buckets.size() < maxKeys) {
            return true;
        }
        synchronized (evictionLock) {
            if (buckets.size() < maxKeys) {
                return true;
            }
            if (Duration.between(lastFullEvictionSweep, now).toMillis() >= 1000L || lastFullEvictionSweep.equals(Instant.EPOCH)) {
                evictExpired(now);
                lastFullEvictionSweep = now;
            }
            return buckets.size() < maxKeys;
        }
    }

    private int evictExpired(Instant now) {
        int removed = 0;
        for (Map.Entry<String, BucketState> entry : buckets.entrySet()) {
            if (isExpired(entry.getValue(), now)) {
                if (buckets.remove(entry.getKey(), entry.getValue())) {
                    removed++;
                }
            }
        }
        return removed;
    }

    private boolean isExpired(BucketState state, Instant now) {
        return !Duration.between(state.lastAccess, now).minus(idleTtl).isNegative();
    }

    private void refill(BucketState state, Instant now) {
        long elapsedNanos = Duration.between(state.lastRefill, now).toNanos();
        if (elapsedNanos <= 0) {
            return;
        }
        long tokensToAdd = (long) (((double) elapsedNanos / (double) refillPeriodNanos) * refillTokens);
        if (tokensToAdd > 0) {
            long updated = Math.min(capacity, state.tokens + tokensToAdd);
            if (updated == capacity) {
                state.tokens = capacity;
                state.lastRefill = now;
            } else {
                long consumedNanos = (long) Math.floor(((double) tokensToAdd / (double) refillTokens) * refillPeriodNanos);
                state.tokens = updated;
                state.lastRefill = state.lastRefill.plusNanos(Math.max(1L, consumedNanos));
            }
        }
    }

    private long computeRetryAfterSeconds(BucketState state, Instant now) {
        long nanosPerToken = Math.max(1L, (long) Math.ceil((double) refillPeriodNanos / (double) refillTokens));
        long elapsedNanos = Math.max(0L, Duration.between(state.lastRefill, now).toNanos());
        long remainingNanos = Math.max(1L, nanosPerToken - elapsedNanos);
        return Math.max(1L, (remainingNanos + 999_999_999L) / 1_000_000_000L);
    }

    private static final class BucketState {
        long tokens;
        Instant lastRefill;
        volatile Instant lastAccess;

        BucketState(long tokens, Instant lastRefill, Instant lastAccess) {
            this.tokens = tokens;
            this.lastRefill = lastRefill;
            this.lastAccess = lastAccess;
        }
    }
}
