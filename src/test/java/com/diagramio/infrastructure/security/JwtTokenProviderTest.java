package com.diagramio.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.diagramio.domain.auth.AccessToken;
import com.diagramio.domain.auth.AccessTokenDenylist;
import com.diagramio.domain.user.User;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.WeakKeyException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JwtTokenProviderTest {

    private static final String SECRET = "test-secret-that-is-at-least-32-bytes-long";
    private static final Instant NOW = Instant.parse("2026-10-26T10:00:00Z");
    private static final User USER = new User(UUID.randomUUID(), "uet", "uet@gmail.com", "hash", NOW);

    private final AccessTokenDenylist denylist = mock(AccessTokenDenylist.class);
    private final JwtTokenProvider provider = providerAt(NOW, SECRET);

    @Test
    void issuedTokenCanBeParsedBackToUserId() {
        String token = provider.issueAccessToken(USER);

        assertThat(provider.authenticate(token)).get().satisfies(access -> {
            assertThat(access.userId()).isEqualTo(USER.id());
            assertThat(access.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
            assertThat(access.fingerprint()).matches("[a-f0-9]{64}");
        });
    }

    @Test
    void tokenIsStillValidJustBeforeExpiry() {
        String token = provider.issueAccessToken(USER);

        assertThat(providerAt(NOW.plus(Duration.ofMinutes(14)), SECRET).authenticate(token))
            .map(AccessToken::userId).contains(USER.id());
    }

    @Test
    void expiredTokenIsRejected() {
        String token = provider.issueAccessToken(USER);

        assertThat(providerAt(NOW.plus(Duration.ofMinutes(15)), SECRET).authenticate(token)).isEmpty();
        verifyNoInteractions(denylist);
    }

    @Test
    void tokenSignedWithAnotherKeyIsRejected() {
        String token = providerAt(NOW, "another-secret-that-is-also-32-bytes-long").issueAccessToken(USER);

        assertThat(provider.authenticate(token)).isEmpty();
        verifyNoInteractions(denylist);
    }

    @Test
    void tamperedTokenIsRejected() {
        String token = provider.issueAccessToken(USER);
        // Đổi ký tự đầu của phần chữ ký (header.payload.signature)
        int signatureStart = token.lastIndexOf('.') + 1;
        char replacement = token.charAt(signatureStart) == 'A' ? 'B' : 'A';
        String tampered = token.substring(0, signatureStart) + replacement + token.substring(signatureStart + 1);

        assertThat(provider.authenticate(tampered)).isEmpty();
    }

    @Test
    void garbageIsRejected() {
        assertThat(provider.authenticate("not-a-jwt")).isEmpty();
        assertThat(provider.authenticate("")).isEmpty();
        verifyNoInteractions(denylist);
    }

    @Test
    void revokingOneJwtDoesNotRevokeAnotherIssuedAtTheSameTime() {
        String first = provider.issueAccessToken(USER);
        String second = provider.issueAccessToken(USER);
        AccessToken access = provider.authenticate(first).orElseThrow();
        when(denylist.isRevoked(access)).thenReturn(true);

        assertThat(provider.authenticate(first)).isEmpty();
        assertThat(provider.authenticate(second)).get().isNotEqualTo(access);
    }

    @Test
    void legacyJwtWithoutIdCanStillBeRevoked() {
        String legacy = Jwts.builder().subject(USER.id().toString())
                .expiration(Date.from(NOW.plusSeconds(60)))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).compact();
        AccessToken access = provider.authenticate(legacy).orElseThrow();
        when(denylist.isRevoked(access)).thenReturn(true);

        assertThat(provider.authenticate(legacy)).isEmpty();
    }

    @Test
    void shortSecretFailsFast() {
        assertThatThrownBy(() -> providerAt(NOW, "too-short"))
                .isInstanceOf(WeakKeyException.class);
    }

    private JwtTokenProvider providerAt(Instant now, String secret) {
        return new JwtTokenProvider(new JwtProperties(secret, 15, 7), Clock.fixed(now, ZoneOffset.UTC), denylist);
    }
}
