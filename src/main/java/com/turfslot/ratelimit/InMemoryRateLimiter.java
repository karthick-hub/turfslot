package com.turfslot.ratelimit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(name = "app.ratelimit.store", havingValue = "memory", matchIfMissing = true)
public class InMemoryRateLimiter implements RateLimiter {

    private static final class Bucket {
        double tokens;
        long lastRefillNanos;
        Bucket(double tokens, long now) { this.tokens = tokens; this.lastRefillNanos = now; }
    }

    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    @Override
    public long tryAcquire(String key, int capacity, Duration refillPeriod) {
        long now = System.nanoTime();
        double perNano = capacity / (double) refillPeriod.toNanos();
        // compute() runs atomically per key: two threads can't both take the last token.
        long[] wait = {0};
        buckets.compute(key, (k, b) -> {
            if (b == null) b = new Bucket(capacity, now);
            b.tokens = Math.min(capacity, b.tokens + (now - b.lastRefillNanos) * perNano);
            b.lastRefillNanos = now;
            if (b.tokens >= 1) {
                b.tokens -= 1;
            } else {
                wait[0] = Math.max(1, (long) Math.ceil((1 - b.tokens) / perNano / 1_000_000_000d));
            }
            return b;
        });
        // Note: idle buckets are never evicted here. Fine for a demo; production uses Redis with TTLs.
        return wait[0];
    }
}
