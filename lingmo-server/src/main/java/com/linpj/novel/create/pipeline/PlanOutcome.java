package com.linpj.novel.create.pipeline;

import com.linpj.novel.create.pojo.pipeline.ChapterOutline;

/** Planner 阶段产出：大纲 + 是否降级（Task 8 自 CreationPipelineService 内部 record 提升） */
record PlanOutcome(ChapterOutline outline, boolean degraded) {
}
