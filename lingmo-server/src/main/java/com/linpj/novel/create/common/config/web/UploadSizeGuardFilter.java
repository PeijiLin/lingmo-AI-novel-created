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

/**
 * 知识库上传大小前置守卫（BUG-13）：超限请求在 multipart 解析前按 Content-Length 直接以
 * 结构化信封拒绝，避免 Tomcat 中途断连导致浏览器只剩网络错误。
 *
 * <p>仅作用于文件上传入口；无 Content-Length（分块传输）时无法预检，仍走框架默认的
 * MaxUploadSizeExceeded 处理。不改变上限配置本身（spring.servlet.multipart.max-request-size）。
 */
@Component
public class UploadSizeGuardFilter extends OncePerRequestFilter {

    /** UPLOADPATHFRAGMENT */
    private static final String UPLOAD_PATH_FRAGMENT = "/customizeKnowledgeBase/upload/file";

    /** 最大值请求大小 */
    private final DataSize maxRequestSize;

    public UploadSizeGuardFilter(
            @Value("${spring.servlet.multipart.max-request-size:10MB}") DataSize maxRequestSize) {
        this.maxRequestSize = maxRequestSize;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri == null || !uri.contains(UPLOAD_PATH_FRAGMENT);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long contentLength = request.getContentLengthLong();
        if (contentLength > maxRequestSize.toBytes()) {
            // 浏览器还在发送请求体时直接回响应会让 fetch 读不到（连接被重置）：
            // 长度已知且不太过离谱时先把请求体排空再回信封，客户端才能拿到结构化错误；
            // 超过上限 4 倍则不排空、直接短路（防恶意大流耗尽带宽）。
            drainQuietly(request, contentLength);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":40000,\"data\":null,\"msg\":\"上传文件过大（上限"
                    + maxRequestSize + "），请压缩后重试\"}");
            return;
        }
        chain.doFilter(request, response);
    }

    /** 排空 */
    private void drainQuietly(HttpServletRequest request, long contentLength) {
        if (contentLength > maxRequestSize.toBytes() * 4) {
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
