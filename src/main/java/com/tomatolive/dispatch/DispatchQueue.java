package com.tomatolive.dispatch;

import java.time.Duration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
public class DispatchQueue {
    static final String KEY = "dispatch:queue";
    private final StringRedisTemplate redis;

    DispatchQueue(StringRedisTemplate redis) { this.redis = redis; }

    public void push(Long orderId) { redis.opsForList().leftPush(KEY, orderId.toString()); }

    Long pop() {
        String v = redis.opsForList().rightPop(KEY, Duration.ofSeconds(2));
        return v == null ? null : Long.valueOf(v);
    }
}