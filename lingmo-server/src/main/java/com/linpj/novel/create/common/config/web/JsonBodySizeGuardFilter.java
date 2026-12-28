package com.linpj.novel.create.common.config.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Locale;
import java.util.Set;

/**
 * JSON 请求体大小前置守卫：带 Content-Length 的 JSON 写请求超限时在进入业务前以结构化信封拒绝，
 * 避免无界请求体（知识库文本、创作入参等）把堆与 embedding 成本打满。
 *
 * <p>仅预检 Content-Length；分块传输无长度头时跳过（由各服务层字段/文本上限兜底）。
 * multipart 不在此列（已有 UploadSizeGuardFilter 与框架上限）；GET 等安全方法不查。
 */
@Component
public class JsonBodySizeGuardFilter extends OncePerRequestFilter {

    /** BODYMETHODS集合 */
    private static final Set<String> BODY_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    /** 最大值JSON请求体大小 */
    private final DataSize maxJsonBodySize;

    public JsonBodySizeGuardFilter(
            @Value("${novel.http.max-json-body-size:2MB}") DataSize maxJsonBodySize) {
        this.maxJsonBodySize = maxJsonBodySize;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String method = request.getMethod();
        if (method == null || !BODY_METHODS.contains(method.toUpperCase(Locale.ROOT))) {
            return true;
        }
        String contentType = request.getContentType();
        return contentType == null || !contentType.toLowerCase(Locale.ROOT).contains("json");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long contentLength = request.getContentLengthLong();
        if (contentLength > maxJsonBodySize.toBytes()) {
            drainQuietly(request, contentLength);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":40000,\"data\":null,\"msg\":\"请求体过大（上限"
                    + maxJsonBodySize + "），请精简后重试\"}");
            return;
        }
        chain.doFilter(request, response);
    }

    /** 排空 */
    private void drainQuietly(HttpServletRequest request, long contentLength) {
        if (contentLength > maxJsonBodySize.toBytes() * 4) {
            return;
        }
        try (var in = request.getInputStream()) {
            if (in == null) {
                return;
            }
            byte[] buf = new byte[8192];
            while (in.read(buf) != -1) {
                // 仅排空，不落盘不解析
            }
        } catch (Exception ignored) {
            // 排空失败不影响拒绝响应
        }
    }
}
