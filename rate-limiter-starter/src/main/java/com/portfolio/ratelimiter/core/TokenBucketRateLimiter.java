package com.portfolio.ratelimiter.core;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Thread-safe in-memory token bucket rate limiter with injectable {@link Clock},
 * idle key expiration ({@code idleTtl}), and strictly bounded memory ({@code maxKeys}).
 * <p>
 * A bucket is only eligible for idle eviction once it has been idle for at least {@code idleTtl}
 * AND would already be refilled to full {@code capacity}, ensuring idle expiration never grants
 * quota early. When {@code maxKeys} is reached and no keys can be evicted, new unseen keys are
 * rejected (fail-closed) with a {@code Retry-After} derived from the earliest upcoming eviction.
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
    private final AtomicInteger keyCount = new AtomicInteger(0);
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

        if (!buckets.containsKey(key) && keyCount.get() >= maxKeys) {
            maybeEvictExpired(now);
        }

        AtomicReference<RateLimitDecision> decisionRef = new AtomicReference<>();
        buckets.compute(key, (k, existing) -> {
            BucketState state = existing;
            if (state == null) {
                if (!tryAcquireKeySlot()) {
                    decisionRef.set(RateLimitDecision.reject(capacity, computeMapFullRetryAfterSeconds(now)));
                    return null;
                }
                state = new BucketState(capacity, now, now);
            } else if (isEvictable(state, now)) {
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

    private boolean tryAcquireKeySlot() {
        while (true) {
            int current = keyCount.get();
            if (current >= maxKeys) {
                return false;
            }
            if (keyCount.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }

    private void maybeEvictExpired(Instant now) {
        synchronized (evictionLock) {
            if (keyCount.get() < maxKeys) {
                return;
            }
            if (lastFullEvictionSweep.equals(Instant.EPOCH)
                    || Duration.between(lastFullEvictionSweep, now).toMillis() >= 1000L) {
                evictExpired(now);
                lastFullEvictionSweep = now;
            }
        }
    }

    private int evictExpired(Instant now) {
        int removed = 0;
        for (Map.Entry<String, BucketState> entry : buckets.entrySet()) {
            if (isEvictable(entry.getValue(), now)) {
                if (buckets.remove(entry.getKey(), entry.getValue())) {
                    keyCount.decrementAndGet();
                    removed++;
                }
            }
        }
        return removed;
    }

    /**
     * A bucket can only be discarded if it has been idle for at least {@code idleTtl}
     * AND has already refilled back to full {@code capacity}.
     */
    private boolean isEvictable(BucketState state, Instant now) {
        if (Duration.between(state.lastAccess, now).minus(idleTtl).isNegative()) {
            return false;
        }
        return projectedTokens(state, now) >= capacity;
    }

    private long projectedTokens(BucketState state, Instant now) {
        long elapsedNanos = Duration.between(state.lastRefill, now).toNanos();
        if (elapsedNanos <= 0) {
            return state.tokens;
        }
        long tokensToAdd = (long) (((double) elapsedNanos / (double) refillPeriodNanos) * refillTokens);
        return Math.min(capacity, state.tokens + Math.max(0L, tokensToAdd));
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

    private long computeMapFullRetryAfterSeconds(Instant now) {
        long minSeconds = Long.MAX_VALUE;
        for (BucketState state : buckets.values()) {
            Instant idleReadyAt = state.lastAccess.plus(idleTtl);
            long missingTokens = Math.max(0L, capacity - projectedTokens(state, now));
            long nanosPerToken = Math.max(1L, (long) Math.ceil((double) refillPeriodNanos / (double) refillTokens));
            Instant fullRefillAt = missingTokens == 0
                    ? now
                    : now.plusNanos(Math.multiplyExact(missingTokens, nanosPerToken));
            Instant evictableAt = idleReadyAt.isAfter(fullRefillAt) ? idleReadyAt : fullRefillAt;
            long remainingNanos = Math.max(1L, Duration.between(now, evictableAt).toNanos());
            long seconds = Math.max(1L, (remainingNanos + 999_999_999L) / 1_000_000_000L);
            if (seconds < minSeconds) {
                minSeconds = seconds;
            }
        }
        if (minSeconds == Long.MAX_VALUE) {
            return Math.max(1L, (idleTtl.toNanos() + 999_999_999L) / 1_000_000_000L);
        }
        return minSeconds;
    }

    private static final class BucketState {
        volatile long tokens;
        volatile Instant lastRefill;
        volatile Instant lastAccess;

        BucketState(long tokens, Instant lastRefill, Instant lastAccess) {
            this.tokens = tokens;
            this.lastRefill = lastRefill;
            this.lastAccess = lastAccess;
        }
    }
}
