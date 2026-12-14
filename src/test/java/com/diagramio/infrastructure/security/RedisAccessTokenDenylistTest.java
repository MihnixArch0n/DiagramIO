package com.diagramio.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.diagramio.domain.auth.AccessToken;
import com.diagramio.domain.exception.TokenRevocationUnavailableException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class RedisAccessTokenDenylistTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    private static final UUID USER = UUID.randomUUID();
    private static final String FINGERPRINT = "a".repeat(64);
    private static final String KEY = "diagramio:auth:revoked-access:" + FINGERPRINT;

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final RedisAccessTokenDenylist denylist = new RedisAccessTokenDenylist(redis,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    @SuppressWarnings("unchecked")
    void revokeStoresOnlyFingerprintWithRemainingLifetimeRoundedUp() {
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);

        denylist.revoke(new AccessToken(USER, FINGERPRINT, NOW.plusMillis(200).plusNanos(1)));

        verify(values).set(KEY, "1", Duration.ofMillis(201));
    }

    @Test
    void alreadyExpiredTokenDoesNotCreateKey() {
        denylist.revoke(new AccessToken(USER, FINGERPRINT, NOW));

        verifyNoInteractions(redis);
    }

    @Test
    void lookupDistinguishesMissingKeyFromUnavailableStorage() {
        var token = new AccessToken(USER, FINGERPRINT, NOW.plusSeconds(5));
        when(redis.hasKey(KEY)).thenReturn(false, true)
                .thenThrow(new RedisConnectionFailureException("connection failed"));

        assertThat(denylist.isRevoked(token)).isFalse();
        assertThat(denylist.isRevoked(token)).isTrue();
        assertThatThrownBy(() -> denylist.isRevoked(token))
                .isInstanceOf(TokenRevocationUnavailableException.class);
    }
}