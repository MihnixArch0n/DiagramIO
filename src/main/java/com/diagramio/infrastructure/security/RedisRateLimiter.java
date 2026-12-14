package com.diagramio.infrastructure.security;

import java.util.List;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

public final class RedisRateLimiter {

    public enum Quota {
        LOGIN("login", 5),
        REGISTER("register", 5),
        PUBLIC_SHARE("public-share", 30),
        PUBLIC_DIAGRAM("public-diagram", 30),
        REFRESH_TOKEN("refresh-token", 30),
        HEALTH("health", 60),
        OPENAPI("openapi", 60);

        private final String bucket;
        private final String limit;

        Quota(String bucket, int limit) {
            this.bucket = bucket;
            this.limit = Integer.toString(limit);
        }
    }

    private static final DefaultRedisScript<Long> SCRIPT = script();

    private static DefaultRedisScript<Long> script() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("redis/rate-limit.lua"));
        script.setResultType(Long.class);
        return script;
    }
    private final StringRedisTemplate redis;

    public RedisRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** Returns zero when admitted, otherwise the seconds until the next available attempt. */
    public long retryAfterSeconds(Quota quota, String ip) {
        Long result = redis.execute(SCRIPT, List.of("diagramio:ratelimit:" + quota.bucket + ":" + ip),
                UUID.randomUUID().toString(), quota.limit);
        if (result == null || result < 0) {
            throw new IllegalStateException("Redis returned an invalid rate limit result");
        }
        return result;
    }
}
