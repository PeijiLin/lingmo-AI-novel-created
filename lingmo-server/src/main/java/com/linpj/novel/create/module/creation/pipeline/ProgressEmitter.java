package com.linpj.novel.create.module.creation.pipeline;

import com.linpj.novel.create.module.creation.pipeline.model.AgentEvent;
import com.linpj.novel.create.module.creation.pipeline.model.StageEvent;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/**
 * SSE 进度发射器：封装 Sinks.Many，向客户端推送 stage / content 混合事件流（设计 4.3 协议）
 *
 * <p>content 在发射器内部攒批合并（时间窗/字符阈值先到先发，阶段事件与终态前强制 flush 保序），
 * 协议形状不变（仍是 {"text": 合并文本}）；丢弃模式入口早退，不付序列化费用。
 * 合并窗口/字符数 ≤0 时逐 chunk 直发（旧行为）。
 *
 *   event: stage    data: {"code":"WRITING","status":"STARTED","index":2,"total":4}
 *   event: content  data: {"text":"夜色渐沉"}
 *
 * @author HL
 */
public class ProgressEmitter {

    /** sink */
    private final Sinks.Many<ServerSentEvent<String>> sink;

    /** 可选桥接监听器（用于将攒批/过滤后的 stage 与 content 事件转接至外部枢纽） */
    private final BiConsumer<String, String> bridgeListener;

    /** 可选正文过滤器（跨 chunk 的内部标记在出口被拦下） */
    private com.linpj.novel.create.common.utils.DraftStreamSanitizer contentFilter;

    /** 合并时间窗口（≤0 关闭合并） */
    private final Duration mergeWindow;

    /** 合并字符阈值（合并文本达到即发；≤0 关闭合并） */
    private final int mergeChars;

    /** content 攒批缓冲（同步累积，flush 点统一发出） */
    private final StringBuilder contentBuffer = new StringBuilder();

    /** 本批首个 chunk 的纳秒时刻（窗口判定起点） */
    private long bufferStartedNanos;

    /** 缓冲并发锁（模型流线程写入与管道线程发阶段事件互斥） */
    private final Object bufferLock = new Object();

    /** 心跳间隔（≤0 关闭；注释帧重置前端字节级 idle 计时，不进归约器） */
    private final Duration heartbeatInterval;

    /** 心跳调度器（懒创建，complete/error 时停） */
    private volatile ScheduledExecutorService heartbeatScheduler;

    /** 心跳调度句柄 */
    private volatile ScheduledFuture<?> heartbeatFuture;

    /** 本次运行的 taskId（入口盖章；随 stage 事件一并下发，供前端在运行中即可发起取消/查询） */
    private volatile Long taskId;

    /** 构造发射器（sink 为多播通道；合并/心跳参数决定攒批与心跳行为） */
    private ProgressEmitter(Sinks.Many<ServerSentEvent<String>> sink, Duration mergeWindow, int mergeChars,
                            Duration heartbeatInterval) {
        this(sink, mergeWindow, mergeChars, heartbeatInterval, null);
    }

    /** 构造发射器（支持纯 sink、纯 bridgeListener 或丢弃模式） */
    private ProgressEmitter(Sinks.Many<ServerSentEvent<String>> sink, Duration mergeWindow, int mergeChars,
                            Duration heartbeatInterval, BiConsumer<String, String> bridgeListener) {
        this.sink = sink;
        this.mergeWindow = mergeWindow == null ? Duration.ZERO : mergeWindow;
        this.mergeChars = mergeChars;
        this.heartbeatInterval = heartbeatInterval == null ? Duration.ZERO : heartbeatInterval;
        this.bridgeListener = bridgeListener;
    }

    /** 异步模式用：丢弃式发射器（不产生 SSE 流，仅驱动状态机） */
    private static final ProgressEmitter DISCARDING = new ProgressEmitter(null, Duration.ZERO, 0, Duration.ZERO, null);

    /** 创建同步发射器（默认合并 50ms/64 字 + 心跳 20s，可经配置覆写） */
    public static ProgressEmitter create() {
        return create(Duration.ofMillis(50), 64, Duration.ofSeconds(20));
    }

    /** 按合并参数创建同步发射器（窗口≤0 或字符≤0 = 关闭合并逐 chunk 直发；不带心跳） */
    public static ProgressEmitter create(Duration mergeWindow, int mergeChars) {
        return create(mergeWindow, mergeChars, Duration.ZERO);
    }

    /** 按合并与心跳参数创建同步发射器（心跳间隔≤0 = 关闭） */
    public static ProgressEmitter create(Duration mergeWindow, int mergeChars, Duration heartbeatInterval) {
        return new ProgressEmitter(Sinks.many().unicast().onBackpressureBuffer(), mergeWindow, mergeChars,
                heartbeatInterval, null);
    }

    /** 创建桥接发射器：复用攒批与正文过滤器管线，将事件转发给外部监听器（无自带 SSE sink/心跳） */
    public static ProgressEmitter bridging(Duration mergeWindow, int mergeChars,
                                           BiConsumer<String, String> listener) {
        return new ProgressEmitter(null, mergeWindow, mergeChars, Duration.ZERO, listener);
    }

    /** 是否为丢弃模式（既无 SSE sink 也无桥接监听器） */
    private boolean isDiscarding() {
        return sink == null && bridgeListener == null;
    }

    /** 异步执行专用：所有事件丢弃（任务进度靠 creation_task 状态机查询） */
    public static ProgressEmitter discarding() {
        return DISCARDING;
    }

    /** 同步 SSE 链路启用正文过滤；异步丢弃式发射器无需设置。 */
    public void setContentFilter(com.linpj.novel.create.common.utils.DraftStreamSanitizer filter) {
        this.contentFilter = filter;
    }

    /** 是否启用合并 */
    private boolean mergeEnabled() {
        return !mergeWindow.isZero() && !mergeWindow.isNegative() && mergeChars > 0;
    }

    /** 强刷合并缓冲（拼接多 chunk 为一个 content 事件发出；空缓冲无操作） */
    private void flushBufferLocked() {
        if (contentBuffer.length() == 0) {
            return;
        }
        String merged = contentBuffer.toString();
        contentBuffer.setLength(0);
        emit("content", JsonUtil.toJson(Map.of("text", merged)));
    }

    /** 强刷合并缓冲（对外入口：阶段切换/终态前保序调用） */
    public void flushBuffer() {
        synchronized (bufferLock) {
            flushBufferLocked();
        }
    }

    /** 绑定本次运行的 taskId（入口创建任务后调用；stage 事件缺失 taskId 时由此补齐） */
    public void setTaskId(Long taskId) {
        this.taskId = taskId;
    }

    /** 推送阶段事件（STARTED / REVISION / COMPLETED / FAILED）：先刷 content 缓冲保序 */
    public void emitStage(StageEvent event) {
        if (isDiscarding()) {
            return;
        }
        if (event != null && event.getTaskId() == null && taskId != null) {
            // 入口绑定后，每个 stage 事件都携带 taskId：前端无需等 COMPLETED 才知道任务号（运行中可取消）
            event.setTaskId(taskId);
        }
        synchronized (bufferLock) {
            flushBufferLocked();
            if (event != null && "REVISION".equals(event.getStatus()) && contentFilter != null) {
                contentFilter.reset();
            }
        }
        emit("stage", JsonUtil.toJson(event));
    }

    /** 推送正文增量（Writer/Polisher 的 token 流）：攒批合并后发出；丢弃模式入口早退 */
    public void emitContent(String text) {
        if (isDiscarding()) {
            return; // 丢弃模式：连过滤与序列化一并省去（异步管道不消费文本）
        }
        if (text == null || text.isEmpty()) {
            return;
        }
        String safe = contentFilter == null ? text : contentFilter.push(text);
        if (safe == null || safe.isEmpty()) {
            return;
        }
        if (!mergeEnabled()) {
            emit("content", JsonUtil.toJson(Map.of("text", safe)));
            return;
        }
        synchronized (bufferLock) {
            long now = System.nanoTime();
            if (contentBuffer.length() > 0
                    && now - bufferStartedNanos >= mergeWindow.toNanos()) {
                flushBufferLocked();
            }
            if (contentBuffer.length() == 0) {
                bufferStartedNanos = now;
            }
            contentBuffer.append(safe);
            if (contentBuffer.length() >= mergeChars) {
                flushBufferLocked();
            }
        }
    }

    /** 流收尾前放行过滤器里残留的安全文本，并刷出合并缓冲（过滤器尾巴先入缓冲再发出） */
    public void flushContent() {
        if (isDiscarding()) {
            return;
        }
        if (contentFilter != null) {
            String tail = contentFilter.flush();
            if (tail != null && !tail.isEmpty()) {
                synchronized (bufferLock) {
                    contentBuffer.append(tail);
                }
            }
        }
        flushBuffer();
    }

    /**
     * 推送 Agent 进度事件（自主性改造 R0：单一 agent 通道 + kind 判别）。
     * 事件名固定 "agent"，类别由 {@link AgentEvent#getKind()} 区分（七类）——
     * 向后兼容：老 stage/content 事件零改动，前端不认识 agent 事件可忽略。
     */
    public void emitAgent(AgentEvent event) {
        if (event == null) {
            return;
        }
        flushBuffer();
        emit("agent", JsonUtil.toJson(event));
    }

    /** 发出原始事件（丢弃模式 sink 与 bridgeListener 均为空时直接返回） */
    private void emit(String eventName, String data) {
        if (isDiscarding()) {
            return;
        }
        if (bridgeListener != null) {
            try {
                bridgeListener.accept(eventName, data);
            } catch (Exception e) {
                org.slf4j.LoggerFactory.getLogger(ProgressEmitter.class)
                        .debug("SSE 桥接事件监听器异常，已忽略: event={}", eventName, e);
            }
        }
        if (sink == null) {
            return;
        }
        ServerSentEvent<String> sse = ServerSentEvent.<String>builder()
                .event(eventName)
                .data(data)
                .build();
        // tryEmitNext：客户端断连后静默丢弃，不中断管道（产物仍会落库）
        Sinks.EmitResult result = sink.tryEmitNext(sse);
        if (result.isFailure()) {
            org.slf4j.LoggerFactory.getLogger(ProgressEmitter.class)
                    .debug("SSE 事件推送被丢弃（客户端可能已断连）：{}", result);
        }
    }

    /** 启动静默心跳（幂等：重复调用不重复建调度器；丢弃模式/间隔≤0 时无操作） */
    public synchronized void startHeartbeat() {
        if (sink == null || heartbeatInterval.isZero() || heartbeatInterval.isNegative()
                || heartbeatFuture != null) {
            return;
        }
        if (heartbeatScheduler == null || heartbeatScheduler.isShutdown()) {
            ThreadFactory factory = runnable -> {
                Thread thread = new Thread(runnable, "sse-heartbeat");
                thread.setDaemon(true);
                return thread;
            };
            heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(factory);
        }
        long intervalMs = heartbeatInterval.toMillis();
        heartbeatFuture = heartbeatScheduler.scheduleWithFixedDelay(this::emitHeartbeat,
                intervalMs, intervalMs, TimeUnit.MILLISECONDS);
    }

    /** 停止心跳并释放调度线程（complete/error 时自动调用） */
    public synchronized void stopHeartbeat() {
        if (heartbeatFuture != null) {
            heartbeatFuture.cancel(false);
            heartbeatFuture = null;
        }
        if (heartbeatScheduler != null) {
            heartbeatScheduler.shutdownNow();
            heartbeatScheduler = null;
        }
    }

    /** 发一帧 SSE 注释心跳（前端解析器忽略、仅重置 idle 计时；发送失败静默） */
    private void emitHeartbeat() {
        if (sink == null) {
            return;
        }
        try {
            sink.tryEmitNext(ServerSentEvent.<String>builder().comment("heartbeat").build());
        } catch (RuntimeException ignored) {
            // 心跳失败不影响管道（断连时 sink 已终止，后续 tryEmit 返回失败结果即可）
        }
    }

    /** 结束事件流（先停心跳、放行过滤器并刷合并缓冲再发完成信号） */
    public void complete() {
        stopHeartbeat();
        flushContent();
        if (sink != null) {
            sink.tryEmitComplete();
        }
    }

    /** 异常终止事件流（先停心跳、刷合并缓冲再发错误信号） */
    public void error(Throwable t) {
        stopHeartbeat();
        flushBuffer();
        if (sink != null) {
            sink.tryEmitError(t);
        }
    }

    /** 事件流（订阅后才启动管道的同步链路入口） */
    public Flux<ServerSentEvent<String>> asFlux() {
        return sink.asFlux();
    }
}
