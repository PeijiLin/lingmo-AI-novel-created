package com.linpj.novel.create.common.interceptor;

import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.utils.JwtUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 认证拦截器：校验 Bearer 前缀 + 登出黑名单 + 请求结束后清理 ThreadLocal，防止线程池复用导致的用户信息串号
 *
 * @author HL
 */
@Component
@Slf4j
public class AuthInterceptor implements HandlerInterceptor {

    /** BEARERPREFIX */
    private static final String BEARER_PREFIX = "Bearer ";

    /** JWT工具类 */
    private final JwtUtils jwtUtils;
    /** 字符串Redis模板 */
    private final StringRedisTemplate stringRedisTemplate;

    public AuthInterceptor(JwtUtils jwtUtils, StringRedisTemplate stringRedisTemplate) {
        this.jwtUtils = jwtUtils;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String authHeader = request.getHeader("Authorization");
        String requestURI = request.getRequestURI(); // 获取真实请求路径
        String method = request.getMethod();
        log.info("=== AuthInterceptor 访问路径: {} {}", method, requestURI);
        // CORS 预检请求不带 Authorization，交给 CORS 处理器响应，不能在此拒绝
        if ("OPTIONS".equalsIgnoreCase(method)) {
            return true;
        }
        // 必须携带合法的 Bearer 前缀（原先 substring(7) 会把非 Bearer 头也当作 token 解析）
        if (StringUtils.isBlank(authHeader) || !authHeader.startsWith(BEARER_PREFIX)) {
            throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR);
        }
        String accessToken = authHeader.substring(BEARER_PREFIX.length()).trim();
        if (accessToken.isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR);
        }
        // 登出黑名单（logout 写入）：命中即拒绝。Redis 故障时 fail-open 放行——
        // 否则 Redis 抖动会把全站锁死，且其本就是刷新/记忆链路的既有依赖。
        try {
            if (Boolean.TRUE.equals(stringRedisTemplate.hasKey("blacklist:access_token:" + accessToken))) {
                // DEF-13：凭证无效/过期/登出对外统一 40100，不泄漏凭证状态
                throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR);
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("黑名单校验失败，放行本次请求: {}", e.getMessage());
        }
        try {
            String userId = jwtUtils.getUserIdFromToken(accessToken);
            UserStatusContext.set("userId", userId);
            return true;
        } catch (Exception e) {
            // DEF-13：伪造/篡改/过期 token 与「无 token」同码，消除可观察差异
            throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR);
        }
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        // 请求结束清理 ThreadLocal，避免线程复用携带上一个请求的用户上下文
        UserStatusContext.clear();
    }
}
