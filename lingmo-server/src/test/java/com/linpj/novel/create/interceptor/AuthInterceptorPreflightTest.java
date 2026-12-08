package com.linpj.novel.create.interceptor;

import com.linpj.novel.create.utils.JwtUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 浏览器预检请求不带 Authorization，拦截器必须放行，否则预检返回 500。 */
class AuthInterceptorPreflightTest {

    @Test
    void optionsPreflightIsPassedThrough() throws Exception {
        AuthInterceptor interceptor = new AuthInterceptor(mock(JwtUtils.class));
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("OPTIONS");
        when(request.getRequestURI()).thenReturn("/api/user/me");

        assertTrue(interceptor.preHandle(request, mock(HttpServletResponse.class), new Object()));
    }
}
