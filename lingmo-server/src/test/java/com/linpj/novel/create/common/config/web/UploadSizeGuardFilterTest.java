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

/** BUG-13 regression: oversize uploads are rejected with an envelope before multipart parsing. */
class UploadSizeGuardFilterTest {

    private static final String UPLOAD_URI = "/api/customizeKnowledgeBase/upload/file";

    private HttpServletRequest request(String uri, long contentLength) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRequestURI()).thenReturn(uri);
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
    void oversizeUploadIsRejectedWithEnvelopeBeforeChain() throws Exception {
        UploadSizeGuardFilter filter = new UploadSizeGuardFilter(DataSize.ofMegabytes(10));
        HttpServletRequest request = request(UPLOAD_URI, 11L * 1024 * 1024);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertTrue(response.getContentAsString().contains("code\":40000"), response.getContentAsString());
    }

    @Test
    void withinLimitPassesThrough() throws Exception {
        UploadSizeGuardFilter filter = new UploadSizeGuardFilter(DataSize.ofMegabytes(10));
        HttpServletRequest request = request(UPLOAD_URI, 1024);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    @Test
    void otherPathsAreNotGuarded() throws Exception {
        UploadSizeGuardFilter filter = new UploadSizeGuardFilter(DataSize.ofMegabytes(10));
        HttpServletRequest request = request("/api/user/login", 20L * 1024 * 1024);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }
}
