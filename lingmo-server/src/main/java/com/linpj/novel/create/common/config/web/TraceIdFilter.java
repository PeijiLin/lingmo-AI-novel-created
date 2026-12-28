package com.linpj.novel.create.common.config.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import com.linpj.novel.create.common.context.TraceContext;

/**
 * 请求级 traceId 过滤器：优先透传合法的上游 {@code X-Trace-Id}，否则生成 UUID。
 * 写入 MDC 与响应头，并在 finally 还原原值（避免线程池复用串扰）；
 * 所有业务日志与统一信封（{@code BaseResponse.traceId}）据此串联。
 * 置于最高优先级，保证鉴权/异常处理日志里也有 traceId。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    /** HEADER */
    public static final String HEADER = "X-Trace-Id";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String incoming = request.getHeader(HEADER);
        String traceId = TraceContext.isValid(incoming) ? incoming : UUID.randomUUID().toString();
        String previous = TraceContext.currentTraceId();
        TraceContext.setTraceId(traceId);
        response.setHeader(HEADER, traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            TraceContext.setTraceId(previous);
        }
    }
}
