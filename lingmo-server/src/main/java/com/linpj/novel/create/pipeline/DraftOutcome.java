package com.linpj.novel.create.pipeline;

import com.linpj.novel.create.pojo.pipeline.ReviewReport;

/** 闭环产出：终稿 + 是否降级（Task 8 自 CreationPipelineService 内部 record 提升） */
record DraftOutcome(String draft, boolean degraded, int adoptedRound, boolean rolledBack,
                    ReviewReport review) {
}
