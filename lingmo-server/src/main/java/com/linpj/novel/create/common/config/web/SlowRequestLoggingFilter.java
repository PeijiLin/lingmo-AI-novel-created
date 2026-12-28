package com.linpj.novel.create.common.config.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 慢请求日志（DEF-01 配套）：超过阈值的请求在完成时以 WARN 落一条带 traceId 的记录，
 * 供「接口整体挂起」类事件事后归因（请求在途时本过滤器不产生日志——
 * 挂起中的堆积请求需配合 {@code /health/diagnostics} 探针与 jstack，见排障手册）。
 *
 * <p>阈值可配（{@code novel.pipeline.slow-request-warn-ms}，默认 10000，0 = 关闭）。
 * 只记录方法、URI 与耗时，不落请求体与参数（防止敏感信息进日志）。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class SlowRequestLoggingFilter extends OncePerRequestFilter {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(SlowRequestLoggingFilter.class);

    /** 警告阈值毫秒 */
    private final long warnThresholdMs;

    public SlowRequestLoggingFilter(
            @Value("${novel.pipeline.slow-request-warn-ms:10000}") long warnThresholdMs) {
        this.warnThresholdMs = warnThresholdMs;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (warnThresholdMs <= 0) {
            chain.doFilter(request, response);
            return;
        }
        long start = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;
            if (elapsedMs > warnThresholdMs) {
                log.warn("慢请求: {} {} 耗时={}ms", request.getMethod(),
                        request.getRequestURI(), elapsedMs);
            }
        }
    }
}
