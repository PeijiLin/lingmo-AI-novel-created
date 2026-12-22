package com.linpj.novel.create.module.creation.pojo;

import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;

public record BookCreationRunRequest(long planId, Long expectedPlanVersion, String executionMode, CreationMode mode,
                                     Integer startOrdinal, Integer endOrdinal, Boolean trialEnabled, String idempotencyKey,
                                     Long sourceRunId, Long expectedSourceVersion) {
    public BookCreationRunRequest(long planId, Long expectedPlanVersion, String executionMode, CreationMode mode,
                                  Integer startOrdinal, Integer endOrdinal, Boolean trialEnabled, String idempotencyKey,
                                  Long sourceRunId) {
        this(planId, expectedPlanVersion, executionMode, mode, startOrdinal, endOrdinal, trialEnabled, idempotencyKey,
                sourceRunId, null);
    }

    public record Transition(long expectedVersion, Integer endOrdinal) {}

    public record ExtractionRetry(long expectedVersion, long candidateId) {}
    public enum RetryMode { EXTRACTION, STEP, REWRITE }
    public record ChapterRetry(long expectedVersion, Long candidateId, RetryMode mode, String reason, Boolean confirmImpact) {}
}
