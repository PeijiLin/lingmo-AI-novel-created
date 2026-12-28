package com.linpj.novel.create.module.creation.pipeline;

import com.linpj.novel.create.common.config.properties.AutonomyProperties;
import com.linpj.novel.create.common.config.properties.PipelineFeatures;
import com.linpj.novel.create.common.config.properties.SseStreamingProperties;
import com.linpj.novel.create.common.context.TraceContext;
import com.linpj.novel.create.module.creation.pipeline.model.AsyncCreationTaskMessage;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.messaging.producer.CreationEventProducer;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.module.user.service.UserModelConfigService;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Scheduler;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 管道入口（Task 8 自 CreationPipelineService 拆出）：三入口（同步 SSE /
 * 异步提交 / 消费端直跑）+ 可观测外膜 + 入参规范化与特性快照。
 * 状态机本体在 ModeOrchestrator.execute；本类只负责任务建档、事件投递与
 * traceId/指标外膜。逻辑与拆分前逐字一致。
 */
public final class PipelineEntry {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(PipelineEntry.class);

    /** 创建任务服务 */
    private final CreationTaskService creationTaskService;
    /** 创建事件生产者 */
    private final CreationEventProducer creationEventProducer;
    /** 模式Orchestrator类 */
    private final ModeOrchestrator modeOrchestrator;
    /** 流水线功能 */
    private final PipelineFeatures pipelineFeatures;
    /** 自治配置属性 */
    private final AutonomyProperties autonomyProperties;
    /** 流水线调度器 */
    private final Scheduler pipelineScheduler;
    /** 流水线Metrics类 */
    private PipelineMetrics pipelineMetrics;
    /** 用户自配模型快照服务（setter 注入转发；未注入 = 平台默认路径，单测/存量装配不受影响） */
    private UserModelConfigService userModelConfigService;
    /** SSE 合并/心跳配置（setter 注入；未注入 = 默认 50ms/64 字/20s） */
    private SseStreamingProperties sseStreamingProperties;

    public PipelineEntry(CreationTaskService creationTaskService, CreationEventProducer creationEventProducer,
                         ModeOrchestrator modeOrchestrator, PipelineFeatures pipelineFeatures,
                         AutonomyProperties autonomyProperties, Scheduler pipelineScheduler,
                         PipelineMetrics pipelineMetrics) {
        this.creationTaskService = creationTaskService;
        this.creationEventProducer = creationEventProducer;
        this.modeOrchestrator = modeOrchestrator;
        this.pipelineFeatures = pipelineFeatures;
        this.autonomyProperties = autonomyProperties;
        this.pipelineScheduler = pipelineScheduler;
        this.pipelineMetrics = pipelineMetrics;
    }

    /** 指标注册表注入（Spring 装配时由服务/setter 转发；未注入时无操作）。 */
    public void setMeterRegistry(MeterRegistry meterRegistry) {
        this.pipelineMetrics = new PipelineMetrics(meterRegistry);
    }

    /** 用户模型快照服务注入（由 CreationPipelineService 的 setter 转发）。 */
    public void setUserModelConfigService(UserModelConfigService userModelConfigService) {
        this.userModelConfigService = userModelConfigService;
    }

    /** SSE 流配置注入（由 CreationPipelineService 的 setter 转发；未注入用 emitter 默认合并参数）。 */
    public void setSseStreamingProperties(SseStreamingProperties sseStreamingProperties) {
        this.sseStreamingProperties = sseStreamingProperties;
    }

    /**
     * 提交时盖章用户模型快照：已有 ref（异步消息恢复）则保留；userId 缺席时从登录态补
     * （同步入口在请求线程调用、TTL 尚在）。无服务/无用户时保持 null = 平台默认路径。
     */
    private void applyModelSnapshot(PipelineRequest request) {
        if (request.getModelRef() != null || userModelConfigService == null) {
            return;
        }
        Long userId = request.getUserId();
        if (userId == null) {
            userId = UserStatusContext.getCurrentUserId();
            if (userId != null) {
                request.setUserId(userId);
            }
        }
        if (userId == null || request.getMode() == null) {
            return;
        }
        try {
            request.setModelRef(userModelConfigService.snapshot(userId, request.getMode()));
        } catch (RuntimeException e) {
            // 快照服务本身故障不得阻断创作提交：保持 null 走平台模型（服务侧已有同款兜底，双保险）
            log.warn("用户模型快照失败，保持平台模型: userId={}, mode={}, error={}",
                    userId, request.getMode(), e.getMessage());
        }
    }

    /**
     * 同步模式入口：订阅返回 SSE 混合事件流（stage + content），管道在弹性线程上执行
     */
    public Flux<ServerSentEvent<String>> run(PipelineRequest request) {
        validate(request);
        applyModelSnapshot(request);
        Long taskId = creationTaskService.createRunningTask(
                request.getBookId(), request.getChapterId(), request.getMode().name(),
                featureSnapshot(request));
        ProgressEmitter emitter = sseStreamingProperties == null ? ProgressEmitter.create()
                : ProgressEmitter.create(sseStreamingProperties.toMergeWindow(), sseStreamingProperties.getSseMergeChars(),
                        java.time.Duration.ofSeconds(sseStreamingProperties.getSseHeartbeatSeconds()));
        // 运行中即下发 taskId：前端可在流未结束时调用 /pipeline/task/{id}/cancel 协作式取消
        emitter.setTaskId(taskId);
        emitter.startHeartbeat();
        // P0-01：正文出口统一剥离伏笔注释/markdown 标记，跨 chunk 的半截标记由过滤器暂存
        emitter.setContentFilter(new com.linpj.novel.create.common.utils.DraftStreamSanitizer());
        // traceId 在请求线程捕获、到弹性工作线程恢复（MDC 不随 reactor 调度自动传播）
        String capturedTraceId = TraceContext.capture();
        return emitter.asFlux()
                .doOnSubscribe(subscription -> pipelineScheduler.schedule(() ->
                        TraceContext.callWith(capturedTraceId, () -> {
                            try {
                                executePipeline(request, taskId, emitter);
                            } catch (Exception e) {
                                // executePipeline 内部已兜底，这里防御状态机外的意外异常
                                log.error("管道执行意外异常: mode={}, bookId={}", request.getMode(), request.getBookId(), e);
                                emitter.error(e);
                            }
                        })));
    }

    /**
     * 提交异步创作任务：创建 PENDING 任务 + 投递 Kafka，立即返回任务 ID。
     * 消费者拿到锁 + 幂等栅栏（PENDING -> RUNNING CAS）后才跑管道；
     * 进度不走 SSE，前端轮询 GET /pipeline/task/{id}。
     */
    public Long submitAsyncTask(PipelineRequest request) {
        validate(request);
        applyModelSnapshot(request);
        Long taskId = creationTaskService.createPendingTask(
                request.getBookId(), request.getChapterId(), request.getMode().name(),
                AsyncCreationTaskMessage.of(null, request));
        creationEventProducer.sendCreationTask(AsyncCreationTaskMessage.of(taskId, request));
        return taskId;
    }

    /**
     * 异步执行管道（消费者专用）：丢弃事件流，进度靠 creation_task 状态机。
     * 幂等栅栏（PENDING -> RUNNING CAS）由消费者先行推进，此处直接执行状态机。
     */
    public void runAsync(Long taskId, PipelineRequest request) {
        validate(request);
        applyModelSnapshot(request);
        executePipeline(request, taskId, ProgressEmitter.discarding());
    }

    /**
     * 可观测外膜：补齐 traceId（入口无上下文时以 task-&lt;id&gt; 兜底，保证 Kafka 消费线程
     * 的日志也能按任务检索）并记录执行耗时/成败指标；结束恢复原 MDC（线程池复用防串扰）。
     * 状态机本体在 ModeOrchestrator.execute，行为不变。
     */
    private void executePipeline(PipelineRequest request, Long taskId, ProgressEmitter emitter) {
        String previousTraceId = TraceContext.currentTraceId();
        if (previousTraceId == null) {
            TraceContext.setTraceId("task-" + taskId);
        }
        long startNanos = System.nanoTime();
        boolean success = false;
        try {
            success = modeOrchestrator.execute(request, taskId, emitter);
        } finally {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            pipelineMetrics.recordExecute(
                    request.getMode() == null ? "UNKNOWN" : request.getMode().name(), durationMs, success);
            TraceContext.setTraceId(previousTraceId);
        }
    }

    /** 校验 */
    static void validate(PipelineRequest request) {
        if (request.isPreview() && (request.getUserInput() == null || request.getUserInput().isBlank())) {
            request.setUserInput("请基于本书世界观、人物与前情，生成新章节的章名、简介与正文草稿。");
        }
        if (request.getMode() == null) {
            request.setMode(CreationMode.FAST);
        }
        if (request.getMaxRewriteRounds() < 1) {
            request.setMaxRewriteRounds(1);
        }
        // 重写轮数硬上限 3：止损线不因入参放开
        request.setMaxRewriteRounds(Math.min(3, request.getMaxRewriteRounds()));
    }

    /**
     * 运行时机制开关快照（v2.0 设计 7.1：开关状态记进实验数据行）。
     * 部署默认 + 请求级覆盖的合并结果随任务落 creation_task.params——
     * 每条实验数据自带分组标签，避免后期分不清哪条数据是哪组。
     */
    private Map<String, Object> featureSnapshot(PipelineRequest request) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("mode", request.getMode().name());
        snapshot.put("maxRewriteRounds", request.getMaxRewriteRounds());
        // 预览任务打标：书级预算聚合按此键排除，成本账本仍照常入账
        if (request.isPreview()) {
            snapshot.put("preview", true);
        }
        snapshot.put("features", pipelineFeatures.merged(request.getFeatures()));
        // R0 自主性快照：仅 enabled 时落 params（OFF = params 逐字节现状，基线 diff 安全）。
        // E5 分组自变量 = 该快照（enabled + 节点级 level/maxSteps/tokenBudget）——
        // 实验行自带分组标签，不依赖事后回忆（方案 §11.5）
        if (autonomyProperties != null && autonomyProperties.isEnabled()) {
            snapshot.put("autonomy", autonomyProperties.snapshot(request.getMode(),
                    request.getAutonomyOverrides()));
        }
        return snapshot;
    }
}
