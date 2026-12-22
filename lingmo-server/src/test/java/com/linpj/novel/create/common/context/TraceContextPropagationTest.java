package com.linpj.novel.create.common.context;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 异步链路贯穿：工作线程须恢复提交时的 traceId，执行完毕还原原值（含异常路径）。 */
class TraceContextPropagationTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void callWithRestoresPreviousTraceId() {
        TraceContext.setTraceId("outer-1");
        AtomicReference<String> inside = new AtomicReference<>();

        TraceContext.callWith("inner-2", () -> inside.set(TraceContext.currentTraceId()));

        assertEquals("inner-2", inside.get());
        assertEquals("outer-1", TraceContext.currentTraceId(), "执行后必须还原外层 traceId");
    }

    @Test
    void callWithNullClearsInsideAndRestoresAfter() {
        TraceContext.setTraceId("outer-1");
        AtomicReference<String> inside = new AtomicReference<>("unset");

        TraceContext.callWith(null, () -> inside.set(TraceContext.currentTraceId()));

        assertNull(inside.get(), "null 捕获表示异步入口无上下文，链内不应残留外层值");
        assertEquals("outer-1", TraceContext.currentTraceId());
    }

    @Test
    void callWithRestoresEvenWhenBodyThrows() {
        TraceContext.setTraceId("outer-1");

        assertThrows(IllegalStateException.class, () ->
                TraceContext.callWith("inner-2", () -> {
                    throw new IllegalStateException("boom");
                }));

        assertEquals("outer-1", TraceContext.currentTraceId(), "异常时也必须还原，防止线程复用串扰");
    }
}
