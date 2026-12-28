package com.linpj.novel.create.common.context;

import org.slf4j.MDC;

import java.util.regex.Pattern;

/**
 * 请求/运行级链路追踪上下文（MDC）。
 *
 * <p>traceId 口径与 SSE 事件三级下钻一致：HTTP 层为请求级 UUID（或上游传入的合法值），
 * 流水线层以 runId/nodeId 在 AgentEvent 中表达；日志 pattern 输出 {@code %X{traceId}}。
 * 未设置时返回 null，信封据此省略 traceId 字段（不改变既有响应形状）。
 */
public final class TraceContext {

    /** TRACEIDKEY */
    public static final String TRACE_ID_KEY = "traceId";

    /** 仅允许短标识字符，防止日志注入与超长头污染。 */
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private TraceContext() {
    }

    /** 当前TraceID */
    public static String currentTraceId() {
        return MDC.get(TRACE_ID_KEY);
    }

    public static void setTraceId(String traceId) {
        if (traceId == null) {
            MDC.remove(TRACE_ID_KEY);
        } else {
            MDC.put(TRACE_ID_KEY, traceId);
        }
    }

    /** 清空 */
    public static void clear() {
        MDC.remove(TRACE_ID_KEY);
    }

    /** 判断是否有效 */
    public static boolean isValid(String traceId) {
        return traceId != null && VALID.matcher(traceId).matches();
    }

    /** 当前 traceId 快照（供在入口线程捕获、到工作线程恢复）。 */
    public static String capture() {
        return currentTraceId();
    }

    /**
     * 在指定 traceId 下执行并在结束后（包括异常时）还原原值——异步链路贯穿的最小原语：
     * SSE 订阅线程捕获后传到 boundedElastic 工作线程，或 Kafka 消费线程无上下文时以任务级 id 兜底。
     * traceId 传 null 表示链内不残留外层值。
     */
    public static void callWith(String traceId, Runnable body) {
        String previous = currentTraceId();
        setTraceId(traceId);
        try {
            body.run();
        } finally {
            setTraceId(previous);
        }
    }
}
