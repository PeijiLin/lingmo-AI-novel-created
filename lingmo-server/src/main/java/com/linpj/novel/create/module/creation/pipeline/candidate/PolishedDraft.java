package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/**
 * 润色产物（Task 8 自 CreationPipelineService 内部 record 提升）：
 * text 为放行正文（未润色时为原稿）、review 为复核报告（未润色时可空）、
 * polished 表示是否采用了润色稿。
 */
public record PolishedDraft(String text, ReviewReport review, boolean polished) {
}
