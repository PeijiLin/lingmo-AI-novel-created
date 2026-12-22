package com.linpj.novel.create.common.config.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 基础安全响应头（API 与静态资源通用）。
 *
 * <p>CSP 仅加在非文档页的响应上（API JSON 不需要任何脚本/资源加载，
 * default-src 'none' 安全且无副作用）；Swagger/Knife4j 文档页依赖内联脚本，豁免 CSP。
 */
@Component
public class SecurityHeadersFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
        String uri = request.getRequestURI();
        boolean docPage = uri != null && (uri.contains("doc.html") || uri.contains("swagger")
                || uri.contains("webjars") || uri.contains("/v3/api-docs"));
        if (!docPage) {
            response.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'; base-uri 'none'");
        }
        chain.doFilter(request, response);
    }
}
