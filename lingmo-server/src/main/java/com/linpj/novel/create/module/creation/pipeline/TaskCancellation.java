package com.linpj.novel.create.module.creation.pipeline;

import com.linpj.novel.create.module.creation.service.CreationTaskService;

/**
 * 协作式取消检查（任务取消链路）：pipeline 在阶段边界调用，命中 cancel_requested 即抛出
 * {@link CreationCancelledException}；服务缺位/查询故障按未取消处理（绝不因探测失败阻断创作）。
 */
public final class TaskCancellation {

    private TaskCancellation() {
    }

    /** 检查 */
    public static void check(CreationTaskService creationTaskService, Long taskId) {
        if (creationTaskService != null && taskId != null && creationTaskService.isCancelRequested(taskId)) {
            throw new CreationCancelledException("用户已取消任务（已产生的阶段产物保留）");
        }
    }
}
