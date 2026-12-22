package com.linpj.novel.create.common.interceptor;

import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.utils.JwtUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 浏览器预检请求不带 Authorization，拦截器必须放行，否则预检返回 500。 */
class AuthInterceptorPreflightTest {

    @AfterEach
    void tearDown() {
        UserStatusContext.clear();
    }

    @Test
    void optionsPreflightIsPassedThrough() throws Exception {
        AuthInterceptor interceptor = new AuthInterceptor(mock(JwtUtils.class), mock(StringRedisTemplate.class));
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("OPTIONS");
        when(request.getRequestURI()).thenReturn("/api/user/me");

        assertTrue(interceptor.preHandle(request, mock(HttpServletResponse.class), new Object()));
    }

    private HttpServletRequest bearerRequest(String token) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn("/api/user/me");
        when(request.getHeader("Authorization")).thenReturn("Bearer " + token);
        return request;
    }

    @Test
    void blacklistedTokenIsRejectedAfterLogout() throws Exception {
        JwtUtils jwt = mock(JwtUtils.class);
        when(jwt.getUserIdFromToken("revoked-token")).thenReturn("6");
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.hasKey("blacklist:access_token:revoked-token")).thenReturn(Boolean.TRUE);
        AuthInterceptor interceptor = new AuthInterceptor(jwt, redis);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> interceptor.preHandle(bearerRequest("revoked-token"), mock(HttpServletResponse.class), new Object()));
        // DEF-13：登出黑名单令牌与无 token 同码（40100），不泄漏凭证状态
        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), ex.getCode());
    }

    @Test
    void nonBlacklistedTokenPasses() throws Exception {
        JwtUtils jwt = mock(JwtUtils.class);
        when(jwt.getUserIdFromToken("good-token")).thenReturn("6");
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.hasKey("blacklist:access_token:good-token")).thenReturn(Boolean.FALSE);
        AuthInterceptor interceptor = new AuthInterceptor(jwt, redis);

        assertTrue(interceptor.preHandle(bearerRequest("good-token"), mock(HttpServletResponse.class), new Object()));
        assertEquals("6", UserStatusContext.getCurrentUserId().toString());
    }

    @Test
    void forgedTokenIsRejectedWithSameCodeAsMissingToken() throws Exception {
        // DEF-13：伪造/篡改 token 与无 token 统一 40100，外部不可区分
        JwtUtils jwt = mock(JwtUtils.class);
        when(jwt.getUserIdFromToken("forged")).thenThrow(new RuntimeException("bad signature"));
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.hasKey("blacklist:access_token:forged")).thenReturn(Boolean.FALSE);
        AuthInterceptor interceptor = new AuthInterceptor(jwt, redis);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> interceptor.preHandle(bearerRequest("forged"), mock(HttpServletResponse.class), new Object()));
        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), ex.getCode());
    }

    @Test
    void redisFailureFailsOpen() throws Exception {
        JwtUtils jwt = mock(JwtUtils.class);
        when(jwt.getUserIdFromToken("good-token")).thenReturn("6");
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.hasKey("blacklist:access_token:good-token")).thenThrow(new RuntimeException("redis down"));
        AuthInterceptor interceptor = new AuthInterceptor(jwt, redis);

        assertTrue(interceptor.preHandle(bearerRequest("good-token"), mock(HttpServletResponse.class), new Object()));
    }
}
