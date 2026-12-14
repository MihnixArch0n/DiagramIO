package com.diagramio.api.auth;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.diagramio.config.SecurityConfig;
import com.diagramio.infrastructure.security.RedisRateLimiter;
import com.diagramio.infrastructure.security.RedisRateLimiter.Quota;
import com.diagramio.domain.access.Caller;
import com.diagramio.domain.access.ShareRole;
import com.diagramio.domain.auth.AccessToken;
import com.diagramio.domain.auth.AuthService;
import com.diagramio.domain.auth.AuthTokens;
import com.diagramio.domain.exception.ConflictException;
import com.diagramio.domain.exception.UnauthorizedException;
import com.diagramio.domain.user.User;
import com.diagramio.domain.share.ShareService;
import com.diagramio.infrastructure.security.JwtTokenProvider;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@WebMvcTest(AuthController.class)
@Import(SecurityConfig.class)
class AuthControllerTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final AccessToken ACCESS = new AccessToken(USER_ID, "fingerprint", Instant.MAX);
    private static final User USER = new User(USER_ID, "minh", "minh@gmail.com", "$2a$10$hash",
            Instant.parse("2026-10-26T10:00:00Z"));

    @MockitoBean
    private RedisRateLimiter rateLimiter;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AuthService authService;

    @MockitoBean
    private JwtTokenProvider jwtTokenProvider; // SecurityConfig cần; mặc định coi mọi token là không hợp lệ

    @MockitoBean
    private ShareService shareService; // filter X-Share-Token cần; mặc định coi mọi token là không hợp lệ

    @Test
    void loginQuotaExceededReturns429WithoutCallingAuthService() throws Exception {
        when(rateLimiter.retryAfterSeconds(Quota.LOGIN, "127.0.0.1")).thenReturn(43L);
        mockMvc.perform(json(post("/api/v1/auth/login"), "{\"email\":\"uet@gmail.com\",\"password\":\"wrong\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Retry-After", "43"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.error").value("Too Many Requests"))
                .andExpect(jsonPath("$.path").value("/api/v1/auth/login"));
        verify(authService, never()).login(any(), any());
    }

    @Test
    void redisUnavailableRejectsLoginWith503WithoutCallingAuthService() throws Exception {
        when(rateLimiter.retryAfterSeconds(Quota.LOGIN, "127.0.0.1"))
                .thenThrow(new org.springframework.data.redis.RedisConnectionFailureException("unavailable"));
        mockMvc.perform(json(post("/api/v1/auth/login"), "{\"email\":\"uet@gmail.com\",\"password\":\"wrong\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.message").value("Login temporarily unavailable"));
        verify(authService, never()).login(any(), any());
    }

    // ---- register ----

        @Test
        void registerQuotaExceededRejectsEvenMalformedInputBeforeCallingAuthService() throws Exception {
        when(rateLimiter.retryAfterSeconds(Quota.REGISTER, "127.0.0.1")).thenReturn(12L);
        mockMvc.perform(json(post("/api/v1/auth/register"), "{invalid"))
            .andExpect(status().isTooManyRequests())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                .string("Retry-After", "12"))
            .andExpect(jsonPath("$.status").value(429));
        verify(authService, never()).register(any(), any(), any());
        }

    @Test
    void registerReturns201WithoutPasswordHash() throws Exception {
        when(authService.register("minh", "minh@gmail.com", "secret123")).thenReturn(USER);

        mockMvc.perform(json(post("/api/v1/auth/register"),
                        "{\"username\":\"minh\",\"email\":\"minh@gmail.com\",\"password\":\"secret123\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(USER_ID.toString()))
                .andExpect(jsonPath("$.username").value("minh"))
                .andExpect(jsonPath("$.email").value("minh@gmail.com"))
                .andExpect(jsonPath("$.createdAt").value("2026-10-26T10:00:00Z"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist());
    }

    @Test
    void registerRejectsInvalidEmail() throws Exception {
        mockMvc.perform(json(post("/api/v1/auth/register"),
                        "{\"username\":\"minh\",\"email\":\"not-an-email\",\"password\":\"secret123\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
        verify(authService, never()).register(any(), any(), any());
    }

    @Test
    void registerRejectsShortPassword() throws Exception {
        mockMvc.perform(json(post("/api/v1/auth/register"),
                        "{\"username\":\"minh\",\"email\":\"minh@gmail.com\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest());
        verify(authService, never()).register(any(), any(), any());
    }

    @Test
    void registerRejectsMissingFields() throws Exception {
        mockMvc.perform(json(post("/api/v1/auth/register"), "{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void registerRejectsMalformedJson() throws Exception {
        mockMvc.perform(json(post("/api/v1/auth/register"), "{not json"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void registerDuplicateReturns409() throws Exception {
        when(authService.register(any(), any(), any())).thenThrow(new ConflictException("Email is already registered"));

        mockMvc.perform(json(post("/api/v1/auth/register"),
                        "{\"username\":\"uet\",\"email\":\"uet@gmail.com\",\"password\":\"secret123\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Email is already registered"));
    }

    // ---- login ----

    @Test
    void loginReturnsTokens() throws Exception {
        when(authService.login("uet@gmail.com", "uet123456")).thenReturn(new AuthTokens("access", "refresh"));

        mockMvc.perform(json(post("/api/v1/auth/login"), "{\"email\":\"uet@gmail.com\",\"password\":\"uet123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("access"))
                .andExpect(jsonPath("$.refreshToken").value("refresh"))
                .andExpect(jsonPath("$.tokenType").value("Bearer"));
    }

    @Test
    void loginWithWrongCredentialsReturns401() throws Exception {
        when(authService.login(any(), any())).thenThrow(new UnauthorizedException("Invalid email or password"));

        mockMvc.perform(json(post("/api/v1/auth/login"), "{\"email\":\"uet@gmail.com\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid email or password"));
    }

    @Test
    void loginRejectsBlankPassword() throws Exception {
        mockMvc.perform(json(post("/api/v1/auth/login"), "{\"email\":\"uet@gmail.com\",\"password\":\"\"}"))
                .andExpect(status().isBadRequest());
    }

    // ---- refresh-token ----

    @Test
    void refreshTokenQuotaRejectsBeforeTokenRotation() throws Exception {
        when(rateLimiter.retryAfterSeconds(Quota.REFRESH_TOKEN, "127.0.0.1")).thenReturn(28L);

        mockMvc.perform(json(post("/api/v1/auth/refresh-token"), "{\"refreshToken\":\"old\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Retry-After", "28"));

        verify(authService, never()).refresh(any());
    }

    @Test
    void refreshTokenReturnsNewTokens() throws Exception {
        when(authService.refresh("old")).thenReturn(new AuthTokens("access2", "refresh2"));

        mockMvc.perform(json(post("/api/v1/auth/refresh-token"), "{\"refreshToken\":\"old\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("access2"))
                .andExpect(jsonPath("$.refreshToken").value("refresh2"));
    }

    @Test
    void refreshTokenWithInvalidTokenReturns401() throws Exception {
        when(authService.refresh(any())).thenThrow(new UnauthorizedException("Invalid or expired refresh token"));

        mockMvc.perform(json(post("/api/v1/auth/refresh-token"), "{\"refreshToken\":\"bad\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshTokenRejectsBlankToken() throws Exception {
        mockMvc.perform(json(post("/api/v1/auth/refresh-token"), "{\"refreshToken\":\" \"}"))
                .andExpect(status().isBadRequest());
    }

    // ---- logout ----

    @Test
    void logoutRevokesTokenOfCurrentUser() throws Exception {
        mockMvc.perform(json(post("/api/v1/auth/logout"), "{\"refreshToken\":\"rt\"}").with(loggedIn()))
                .andExpect(status().isNoContent());

        verify(authService).logout(ACCESS, "rt");
    }

    @Test
    void logoutRequiresAuthentication() throws Exception {
        mockMvc.perform(json(post("/api/v1/auth/logout"), "{\"refreshToken\":\"rt\"}"))
                .andExpect(status().isUnauthorized());

        verify(authService, never()).logout(any(), any());
    }

    @Test
    void logoutWithOnlyShareLinkReturns401() throws Exception {
        mockMvc.perform(json(post("/api/v1/auth/logout"), "{\"refreshToken\":\"rt\"}").with(shareLinkOnly()))
                .andExpect(status().isUnauthorized());

        verify(authService, never()).logout(any(), any());
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** Giả lập người đã đăng nhập như filter JWT sẽ làm: principal là id người dùng. */
    private static RequestPostProcessor loggedIn() {
        var token = new UsernamePasswordAuthenticationToken(USER_ID, null, List.of());
        token.setDetails(ACCESS);
        return authentication(token);
    }

    /** Chỉ cầm link chia sẻ (filter X-Share-Token đặt principal là Caller, không có userId). */
    private static RequestPostProcessor shareLinkOnly() {
        return authentication(new UsernamePasswordAuthenticationToken(
                Caller.shareToken(UUID.randomUUID(), ShareRole.EDIT), null, List.of()));
    }
}
