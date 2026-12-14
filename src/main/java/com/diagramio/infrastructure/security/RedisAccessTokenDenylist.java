package com.diagramio.infrastructure.security;

import com.diagramio.domain.auth.AccessToken;
import com.diagramio.domain.auth.AccessTokenDenylist;
import com.diagramio.domain.exception.TokenRevocationUnavailableException;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;

public final class RedisAccessTokenDenylist implements AccessTokenDenylist {
    private static final String PREFIX = "diagramio:auth:revoked-access:";

    private final StringRedisTemplate redis;
    private final Clock clock;

    public RedisAccessTokenDenylist(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    @Override
    public boolean isRevoked(AccessToken token) {
        try {
            Boolean revoked = redis.hasKey(key(token));
            if (revoked == null) {
                throw new TokenRevocationUnavailableException();
            }
            return revoked;
        } catch (DataAccessException _) {
            throw new TokenRevocationUnavailableException();
        }
    }

    @Override
    public void revoke(AccessToken token) {
        Duration remaining = Duration.between(clock.instant(), token.expiresAt());
        if (remaining.isNegative() || remaining.isZero()) {
            return;
        }
        // Round up to milliseconds so Redis never expires the entry before the JWT.
        Duration ttl = remaining.plusNanos(999_999).truncatedTo(ChronoUnit.MILLIS);
        try {
            redis.opsForValue().set(key(token), "1", ttl);
        } catch (DataAccessException _) {
            throw new TokenRevocationUnavailableException();
        }
    }

    private static String key(AccessToken token) {
        return PREFIX + token.fingerprint();
    }
}