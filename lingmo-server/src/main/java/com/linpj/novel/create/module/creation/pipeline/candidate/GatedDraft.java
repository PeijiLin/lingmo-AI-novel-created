package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult.SafetyDisposition;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.common.utils.DraftTextSanitizer;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.PipelineOutcome;

/**
 * 定稿前 gate 结果（Task 8 自 CreationPipelineService 内部 record 提升）：
 * text=进入终稿的正文；repaired=正文是否被替换（调用方需 REVISION 重发）。
 * 候选关口（CandidateGate）与主链路关口（gateBeforeFinalize）共用同一放行契约。
 */
public record GatedDraft(String text, boolean repaired, SafetyDisposition safetyDisposition) {

    /** selected */
    public PipelineOutcome selected(StageCode stage, int round, ReviewReport review, boolean degraded) {
        String cleaned = DraftTextSanitizer.clean(text);
        if (cleaned == null || cleaned.isBlank()) {
            throw new IllegalStateException("未生成有效正文");
        }
        return new PipelineOutcome(new PipelineFinalResult(cleaned, stage.name(), round, review, safetyDisposition),
                degraded);
    }
}
