package com.diagramio.infrastructure.security;

import com.diagramio.domain.auth.AccessToken;
import com.diagramio.domain.auth.AccessTokenDenylist;
import com.diagramio.domain.auth.TokenIssuer;
import com.diagramio.domain.user.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Component;

/**
 * Tạo và kiểm tra access token (JWT ký HMAC; jjwt chọn HS256/384/512 theo độ dài khóa).
 * subject = id người dùng.
 */
@Component
public class JwtTokenProvider implements TokenIssuer {

    private final SecretKey key;
    private final JwtParser parser;
    private final Duration accessTokenTtl;
    private final Clock clock;
    private final AccessTokenDenylist denylist;

    public JwtTokenProvider(JwtProperties properties, Clock clock, AccessTokenDenylist denylist) {
        // Khóa ngắn hơn 32 byte bị jjwt từ chối ngay khi khởi động (WeakKeyException)
        this.key = Keys.hmacShaKeyFor(properties.secret().getBytes(StandardCharsets.UTF_8));
        this.accessTokenTtl = Duration.ofMinutes(properties.accessTokenMinutes());
        this.clock = clock;
        this.denylist = denylist;
        this.parser = Jwts.parser().verifyWith(key).clock(() -> Date.from(clock.instant())).build();
    }

    @Override
    public String issueAccessToken(User user) {
        Instant now = clock.instant();
        return Jwts.builder()
                .subject(user.id().toString())
            .id(UUID.randomUUID().toString())
                .claim("username", user.username())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(accessTokenTtl)))
                .signWith(key)
                .compact();
    }

    public Optional<AccessToken> authenticate(String token) {
        return parse(token).filter(accessToken -> !denylist.isRevoked(accessToken));
    }

    private Optional<AccessToken> parse(String token) {
        try {
            var jwt = parser.parseSignedClaims(token);
            Claims claims = jwt.getPayload();
            Date expiration = claims.getExpiration();
            String subject = claims.getSubject();
            if (subject == null || expiration == null || !expiration.toInstant().isAfter(clock.instant())) {
                return Optional.empty();
            }
            // Hash verified signature bytes, which also identifies legacy JWTs issued without a jti.
            return Optional.of(new AccessToken(UUID.fromString(subject), fingerprint(jwt.getDigest()),
                    expiration.toInstant()));
        } catch (JwtException | IllegalArgumentException _) {
            return Optional.empty();
        }
    }

    private static String fingerprint(byte[] signature) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(signature));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
