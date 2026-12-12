package com.turfslot.ratelimit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * Distributed token bucket. The whole read-refill-take step runs as ONE Lua script inside Redis,
 * so it is atomic even with 10 app instances hitting the same key: no "two servers both saw 1 token".
 * Keys expire after one refill period of inactivity, so Redis memory doesn't grow forever.
 */
@Component
@ConditionalOnProperty(name = "app.ratelimit.store", havingValue = "redis")
public class RedisRateLimiter implements RateLimiter {

    private static final String SCRIPT = """
            local key = KEYS[1]
            local capacity = tonumber(ARGV[1])
            local period_ms = tonumber(ARGV[2])
            local t = redis.call('TIME')   -- Redis server clock: all app instances agree on "now"
            local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
            local data = redis.call('HMGET', key, 'tokens', 'ts')
            local tokens = tonumber(data[1]) or capacity
            local ts = tonumber(data[2]) or now
            local rate = capacity / period_ms
            tokens = math.min(capacity, tokens + (now - ts) * rate)
            local wait = 0
            if tokens >= 1 then
              tokens = tokens - 1
            else
              wait = math.ceil((1 - tokens) / rate / 1000)
            end
            redis.call('HSET', key, 'tokens', tokens, 'ts', now)
            redis.call('PEXPIRE', key, period_ms)
            return wait
            """;

    private final StringRedisTemplate redis;
    private final DefaultRedisScript<Long> script = new DefaultRedisScript<>(SCRIPT, Long.class);

    public RedisRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public long tryAcquire(String key, int capacity, Duration refillPeriod) {
        Long wait = redis.execute(script, List.of("rl:" + key),
                String.valueOf(capacity), String.valueOf(refillPeriod.toMillis()));
        return wait == null ? 0 : wait;
    }
}
