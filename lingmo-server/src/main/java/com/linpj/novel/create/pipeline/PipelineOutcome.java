package com.linpj.novel.create.pipeline;

import com.linpj.novel.create.pojo.pipeline.PipelineFinalResult;

/**
 * 管道执行结局（Task 8 自 CreationPipelineService 内部 record 提升）：
 * 终稿结果 + 是否降级（预算/回退等降级动作的冒泡标记）。
 */
record PipelineOutcome(PipelineFinalResult result, boolean degraded) {

    PipelineOutcome withDegradation(boolean additionalDegradation) {
        return new PipelineOutcome(result, degraded || additionalDegradation);
    }
}
