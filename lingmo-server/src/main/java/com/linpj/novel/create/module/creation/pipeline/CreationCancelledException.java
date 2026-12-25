package com.linpj.novel.create.module.creation.pipeline;

/**
 * 任务取消（协作式）：pipeline 在阶段边界检测到 creation_task.cancel_requested 后抛出，
 * 由 ModeOrchestrator.execute 捕获并把任务置为 CANCELLED；已产生的阶段产物保留（不丢失已烧 token 的成果）。
 */
public class CreationCancelledException extends RuntimeException {

    public CreationCancelledException(String message) {
        super(message);
    }
}
