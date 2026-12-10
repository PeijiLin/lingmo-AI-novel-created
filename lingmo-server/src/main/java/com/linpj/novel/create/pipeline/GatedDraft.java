package com.linpj.novel.create.pipeline;

import com.linpj.novel.create.pojo.pipeline.PipelineFinalResult;
import com.linpj.novel.create.pojo.pipeline.PipelineFinalResult.SafetyDisposition;
import com.linpj.novel.create.pojo.pipeline.ReviewReport;
import com.linpj.novel.create.pojo.pipeline.StageCode;
import com.linpj.novel.create.utils.DraftTextSanitizer;

/**
 * 定稿前 gate 结果（Task 8 自 CreationPipelineService 内部 record 提升）：
 * text=进入终稿的正文；repaired=正文是否被替换（调用方需 REVISION 重发）。
 * 候选关口（CandidateGate）与主链路关口（gateBeforeFinalize）共用同一放行契约。
 */
record GatedDraft(String text, boolean repaired, SafetyDisposition safetyDisposition) {

    PipelineOutcome selected(StageCode stage, int round, ReviewReport review, boolean degraded) {
        String cleaned = DraftTextSanitizer.clean(text);
        if (cleaned == null || cleaned.isBlank()) {
            throw new IllegalStateException("未生成有效正文");
        }
        return new PipelineOutcome(new PipelineFinalResult(cleaned, stage.name(), round, review, safetyDisposition),
                degraded);
    }
}
