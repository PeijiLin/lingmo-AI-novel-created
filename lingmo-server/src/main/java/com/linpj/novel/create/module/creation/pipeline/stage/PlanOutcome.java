package com.linpj.novel.create.module.creation.pipeline.stage;

import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/** Planner 阶段产出：大纲 + 是否降级（Task 8 自 CreationPipelineService 内部 record 提升） */
public record PlanOutcome(ChapterOutline outline, boolean degraded) {
}
