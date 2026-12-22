package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/** 闭环产出：终稿 + 是否降级（Task 8 自 CreationPipelineService 内部 record 提升） */
public record DraftOutcome(String draft, boolean degraded, int adoptedRound, boolean rolledBack,
                    ReviewReport review) {
}
