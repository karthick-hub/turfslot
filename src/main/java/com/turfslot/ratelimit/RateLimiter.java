package com.turfslot.ratelimit;

import java.time.Duration;

/**
 * Token bucket: a bucket holds up to `capacity` tokens and refills fully over `refillPeriod`
 * (smoothly, not all at once). Each request takes one token; no token -> rejected.
 * Allows short bursts but caps the average rate.
 *
 * Two implementations:
 *  - InMemoryRateLimiter: default, zero setup, correct for ONE app instance.
 *  - RedisRateLimiter:    app.ratelimit.store=redis, shared by ALL instances (atomic Lua script).
 */
public interface RateLimiter {

    /** @return 0 if allowed, otherwise seconds until a token is available (for Retry-After). */
    long tryAcquire(String key, int capacity, Duration refillPeriod);
}
