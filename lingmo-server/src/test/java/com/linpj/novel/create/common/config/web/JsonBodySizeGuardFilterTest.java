package com.linpj.novel.create.common.config.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.unit.DataSize;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** JSON 请求体大小守卫：超限在进入业务前以结构化信封拒绝；小请求与非 JSON 流量放行。 */
class JsonBodySizeGuardFilterTest {

    private HttpServletRequest request(String method, String contentType, long contentLength) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(method);
        when(request.getContentType()).thenReturn(contentType);
        when(request.getContentLengthLong()).thenReturn(contentLength);
        jakarta.servlet.ServletInputStream stream = mock(jakarta.servlet.ServletInputStream.class);
        try {
            when(stream.read(org.mockito.ArgumentMatchers.any(byte[].class))).thenReturn(-1);
            when(request.getInputStream()).thenReturn(stream);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return request;
    }

    @Test
    void oversizeJsonRejectedWithEnvelopeBeforeChain() throws Exception {
        JsonBodySizeGuardFilter filter = new JsonBodySizeGuardFilter(DataSize.ofMegabytes(2));
        HttpServletRequest request = request("POST", "application/json", 3L * 1024 * 1024);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertTrue(response.getContentAsString().contains("code\":40000"), response.getContentAsString());
        assertTrue(response.getContentAsString().contains("请求体过大"), response.getContentAsString());
    }

    @Test
    void withinLimitPassesThrough() throws Exception {
        JsonBodySizeGuardFilter filter = new JsonBodySizeGuardFilter(DataSize.ofMegabytes(2));
        HttpServletRequest request = request("POST", "application/json;charset=UTF-8", 1024);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    @Test
    void nonJsonAndSafeMethodsAreNotGuarded() throws Exception {
        JsonBodySizeGuardFilter filter = new JsonBodySizeGuardFilter(DataSize.ofMegabytes(2));
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request("GET", "application/json", 100L * 1024 * 1024), response, chain);
        filter.doFilter(request("POST", "multipart/form-data", 100L * 1024 * 1024), response, chain);

        verify(chain, org.mockito.Mockito.times(2)).doFilter(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }
}
