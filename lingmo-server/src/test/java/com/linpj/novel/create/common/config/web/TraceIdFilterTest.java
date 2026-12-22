package com.linpj.novel.create.common.config.web;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import com.linpj.novel.create.common.context.TraceContext;

/** traceId 贯穿：请求级生成/透传、响应头回写、信封携带、MDC 清理。 */
class TraceIdFilterTest {

    private final TraceIdFilter filter = new TraceIdFilter();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void generatesTraceIdWhenHeaderAbsent() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/probe");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> insideMdc = new AtomicReference<>();
        AtomicReference<BaseResponse<?>> envelope = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> {
            insideMdc.set(MDC.get(TraceContext.TRACE_ID_KEY));
            envelope.set(ResultUtils.success("ok"));
        });

        assertNotNull(insideMdc.get(), "链内 MDC 必须有 traceId");
        assertEquals(insideMdc.get(), response.getHeader(TraceIdFilter.HEADER));
        assertEquals(insideMdc.get(), envelope.get().getTraceId(), "统一信封必须携带同一 traceId");
        assertNull(MDC.get(TraceContext.TRACE_ID_KEY), "请求结束后 MDC 必须清理，避免线程复用串扰");
    }

    @Test
    void preservesValidIncomingTraceId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/probe");
        request.addHeader(TraceIdFilter.HEADER, "trace-123_abc");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> insideMdc = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) ->
                insideMdc.set(MDC.get(TraceContext.TRACE_ID_KEY)));

        assertEquals("trace-123_abc", insideMdc.get());
        assertEquals("trace-123_abc", response.getHeader(TraceIdFilter.HEADER));
    }

    @Test
    void regeneratesWhenIncomingTraceIdInvalid() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/probe");
        request.addHeader(TraceIdFilter.HEADER, "bad trace\nwith space");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> insideMdc = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) ->
                insideMdc.set(MDC.get(TraceContext.TRACE_ID_KEY)));

        assertNotNull(insideMdc.get());
        assertNotEquals("bad trace\nwith space", insideMdc.get());
        assertEquals(insideMdc.get(), response.getHeader(TraceIdFilter.HEADER));
    }
}
