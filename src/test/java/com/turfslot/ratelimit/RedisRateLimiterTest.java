package com.turfslot.ratelimit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The Redis token bucket, against a real Redis 7 in Docker. */
@SpringBootTest(properties = "app.ratelimit.store=redis")
@Testcontainers
class RedisRateLimiterTest {

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:7").withExposedPorts(6379);

    @Autowired RateLimiter limiter;
    @Autowired StringRedisTemplate template;

    @Test
    void redisImplementationIsActive() {
        assertThat(limiter).isInstanceOf(RedisRateLimiter.class);
    }

    @Test
    void fiftyParallelRequests_exactlyCapacityAllowed() throws Exception {
        String key = "test:" + UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(50);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> results = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            results.add(pool.submit(() -> { start.await(); return limiter.tryAcquire(key, 5, Duration.ofHours(1)); }));
        }
        start.countDown();
        int allowed = 0;
        for (Future<Long> f : results) if (f.get(10, TimeUnit.SECONDS) == 0) allowed++;
        pool.shutdown();
        assertThat(allowed).isEqualTo(5);   // the Lua script makes read-refill-take atomic
    }

    @Test
    void twoAppInstancesShareOneBudget() {
        // A second limiter object = a second app server talking to the same Redis.
        RateLimiter otherInstance = new RedisRateLimiter(template);
        String key = "test:" + UUID.randomUUID();
        assertThat(limiter.tryAcquire(key, 2, Duration.ofMinutes(1))).isZero();
        assertThat(otherInstance.tryAcquire(key, 2, Duration.ofMinutes(1))).isZero();
        long wait = limiter.tryAcquire(key, 2, Duration.ofMinutes(1));
        assertThat(wait).isBetween(1L, 30L);    // one token refills every 30s
        assertThat(otherInstance.tryAcquire(key, 2, Duration.ofMinutes(1))).isPositive();
    }

    @Test
    void idleKeysExpire() {
        String key = "test:" + UUID.randomUUID();
        limiter.tryAcquire(key, 3, Duration.ofMinutes(1));
        Long ttl = template.getExpire("rl:" + key);
        Long ttlRaw = template.getExpire(key);
        assertThat(Math.max(ttl == null ? -2 : ttl, ttlRaw == null ? -2 : ttlRaw)).isPositive();
    }
}
