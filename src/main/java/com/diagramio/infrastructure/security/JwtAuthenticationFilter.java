package com.diagramio.infrastructure.security;

import com.diagramio.domain.access.Caller;
import com.diagramio.domain.auth.AccessToken;
import com.diagramio.domain.exception.TokenRevocationUnavailableException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Đọc "Authorization: Bearer <JWT>". Token hợp lệ thì đặt người dùng hiện tại (principal = Caller.user(id)).
 *
 * <p>Missing, invalid, or revoked credentials do not establish a user identity. A failure to
 * check revocation is a service error, not an anonymous or authenticated request.
 *
 * <p>Không đánh dấu @Component để Spring Boot không đăng ký nó lần thứ hai ngoài chuỗi security;
 * filter được tạo trong SecurityConfig.
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenProvider jwtTokenProvider;
    private final SecurityErrorWriter errorWriter;

    public JwtAuthenticationFilter(JwtTokenProvider jwtTokenProvider, SecurityErrorWriter errorWriter) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.errorWriter = errorWriter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith(BEARER_PREFIX)) {
            Optional<AccessToken> token;
            try {
                token = jwtTokenProvider.authenticate(header.substring(BEARER_PREFIX.length()).trim());
            } catch (TokenRevocationUnavailableException exception) {
                errorWriter.write(request, response, HttpStatus.SERVICE_UNAVAILABLE.value(), exception.getMessage());
                return;
            }
            token.ifPresent(accessToken -> {
                var authentication = new UsernamePasswordAuthenticationToken(
                        Caller.user(accessToken.userId()), null, List.of());
                authentication.setDetails(accessToken);
                SecurityContextHolder.getContext().setAuthentication(authentication);
            });
        }
        chain.doFilter(request, response);
    }
}
