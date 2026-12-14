package com.diagramio.infrastructure.security;

import com.diagramio.domain.access.Caller;
import com.diagramio.infrastructure.security.RedisRateLimiter.Quota;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

public final class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger(RateLimitFilter.class);
    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();
    private static final RequestMatcher LOGIN = PATHS.matcher(HttpMethod.POST, "/api/v1/auth/login");
    private static final RequestMatcher REGISTER = PATHS.matcher(HttpMethod.POST, "/api/v1/auth/register");
        private static final RequestMatcher REFRESH_TOKEN = PATHS.matcher(HttpMethod.POST, "/api/v1/auth/refresh-token");
        private static final RequestMatcher HEALTH = reads("/api/v1/health");
        private static final RequestMatcher OPENAPI = new OrRequestMatcher(
            reads("/v3/api-docs/**"), reads("/v3/api-docs.yaml"));
    private static final RequestMatcher SHARE = PATHS.matcher(HttpMethod.GET, "/api/v1/shares/{token}");
    private static final RequestMatcher SHARE_HEAD = PATHS.matcher(HttpMethod.HEAD, "/api/v1/shares/{token}");
    private static final RequestMatcher DIAGRAM = PATHS.matcher(HttpMethod.GET, "/api/v1/diagrams/{id}");
    private static final RequestMatcher DIAGRAM_HEAD = PATHS.matcher(HttpMethod.HEAD, "/api/v1/diagrams/{id}");

    private final RedisRateLimiter limiter;
    private final ErrorWriter errorWriter;

    public RateLimitFilter(RedisRateLimiter limiter, ErrorWriter errorWriter) {
        this.limiter = limiter;
        this.errorWriter = errorWriter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Quota quota = quotaFor(request);
        if (quota == null) {
            chain.doFilter(request, response);
            return;
        }

        long retryAfter;
        try {
            retryAfter = limiter.retryAfterSeconds(quota, request.getRemoteAddr());
        } catch (RuntimeException exception) {
            LOG.warn("Rate limit storage unavailable for {}", quota, exception);
            errorWriter.write(request, response, 503,
                    quota == Quota.LOGIN ? "Login temporarily unavailable" : "Service temporarily unavailable");
            return;
        }
        if (retryAfter > 0) {
            response.setHeader("Retry-After", Long.toString(retryAfter));
                errorWriter.write(request, response, 429, quota == Quota.LOGIN
                    ? "Too many login attempts. Please try again later." : "Too many requests. Please try again later.");
            return;
        }
        chain.doFilter(request, response);
    }

    private static Quota quotaFor(HttpServletRequest request) {
        if (LOGIN.matches(request)) {
            return Quota.LOGIN;
        }
        if (REGISTER.matches(request)) {
            return Quota.REGISTER;
        }
        if (REFRESH_TOKEN.matches(request)) {
            return Quota.REFRESH_TOKEN;
        }
        if (HEALTH.matches(request)) {
            return Quota.HEALTH;
        }
        if (OPENAPI.matches(request)) {
            return Quota.OPENAPI;
        }
        if (SHARE.matches(request) || SHARE_HEAD.matches(request)) {
            return Quota.PUBLIC_SHARE;
        }
        if (DIAGRAM.matches(request) || DIAGRAM_HEAD.matches(request)) {
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication == null || !authentication.isAuthenticated()
                    || !(authentication.getPrincipal() instanceof Caller caller) || caller.userId() == null) {
                return Quota.PUBLIC_DIAGRAM;
            }
        }
        return null;
    }

    private static RequestMatcher reads(String pattern) {
        return new OrRequestMatcher(PATHS.matcher(HttpMethod.GET, pattern), PATHS.matcher(HttpMethod.HEAD, pattern));
    }

    @FunctionalInterface
    public interface ErrorWriter {
        void write(HttpServletRequest request, HttpServletResponse response, int status, String message)
                throws IOException;
    }
}
