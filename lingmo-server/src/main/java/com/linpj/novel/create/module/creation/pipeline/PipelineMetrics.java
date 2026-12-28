package com.linpj.novel.create.module.creation.pipeline;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.TimeUnit;

/**
 * 流水线执行指标（可观测基线）：每次管道执行的耗时与成败按 mode/outcome 入账。
 *
 * <p>注册表可空——离线装配/单元测试手工构造 {@code CreationPipelineService} 时无 Spring
 * 上下文，指标静默无操作，绝不反向影响创作主流程。指标写入本身失败仅记 debug 日志。
 */
public class PipelineMetrics {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(PipelineMetrics.class);

    /** DURATIONNAME */
    static final String DURATION_NAME = "pipeline.execute.duration";
    /** COUNTNAME */
    static final String COUNT_NAME = "pipeline.execute.count";

    /** MeterRegistry类 */
    private final MeterRegistry registry;

    public PipelineMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    /** 记录执行 */
    public void recordExecute(String mode, long durationMs, boolean success) {
        if (registry == null) {
            return;
        }
        String modeTag = mode == null || mode.isBlank() ? "UNKNOWN" : mode;
        String outcomeTag = success ? "success" : "failure";
        try {
            Timer.builder(DURATION_NAME)
                    .tag("mode", modeTag)
                    .tag("outcome", outcomeTag)
                    .register(registry)
                    .record(Math.max(0, durationMs), TimeUnit.MILLISECONDS);
            Counter.builder(COUNT_NAME)
                    .tag("mode", modeTag)
                    .tag("outcome", outcomeTag)
                    .register(registry)
                    .increment();
        } catch (RuntimeException e) {
            log.debug("流水线指标记录失败（忽略）: mode={}, {}", modeTag, e.getMessage());
        }
    }
}
