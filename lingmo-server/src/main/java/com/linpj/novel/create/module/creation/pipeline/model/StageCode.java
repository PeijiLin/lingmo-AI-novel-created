package com.linpj.novel.create.module.creation.pipeline.model;

/**
 * 管道阶段编码（SSE stage 事件与 creation_task.current_stage 共用）
 *
 * @author HL
 */
public enum StageCode {
    PLANNING,
    WRITING,
    CRITIC,
    POLISHING,
    /** 上下文装配清单产物（观测用，不推进管道阶段） */
    CONTEXT,
    COMPLETED,
    FAILED
}
