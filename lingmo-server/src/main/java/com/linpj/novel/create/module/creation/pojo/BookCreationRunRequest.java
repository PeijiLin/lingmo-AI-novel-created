package com.linpj.novel.create.module.creation.pojo;

import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;

/** 书籍创建运行请求记录类 */
public record BookCreationRunRequest(long planId, Long expectedPlanVersion, String executionMode, CreationMode mode,
                                     Integer startOrdinal, Integer endOrdinal, Boolean trialEnabled, String idempotencyKey,
                                     Long sourceRunId, Long expectedSourceVersion) {
    public BookCreationRunRequest(long planId, Long expectedPlanVersion, String executionMode, CreationMode mode,
                                  Integer startOrdinal, Integer endOrdinal, Boolean trialEnabled, String idempotencyKey,
                                  Long sourceRunId) {
        this(planId, expectedPlanVersion, executionMode, mode, startOrdinal, endOrdinal, trialEnabled, idempotencyKey,
                sourceRunId, null);
    }

    /** 流转记录类 */
    public record Transition(long expectedVersion, Integer endOrdinal) {}

    /** 基于最新正文重建任务（重建规划基线、取消旧任务并按剩余章节新建任务） */
    public record Rebuild(Long expectedVersion) {}

    /** 提取重试记录类 */
    public record ExtractionRetry(long expectedVersion, long candidateId) {}
    /** 重试模式枚举 */
    public enum RetryMode { EXTRACTION, STEP, REWRITE }
    /** 章节重试记录类 */
    public record ChapterRetry(long expectedVersion, Long candidateId, RetryMode mode, String reason, Boolean confirmImpact) {}
}
