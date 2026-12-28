package com.linpj.novel.create.module.creation.pipeline.model;

import java.util.Objects;
import java.util.UUID;

/** 动作回执记录类 */
public record ActionReceipt(UUID actionId, long bookRunId, Long executionTaskId, Status status) {
    public ActionReceipt {
        Objects.requireNonNull(actionId, "actionId");
        Objects.requireNonNull(status, "status");
        if (bookRunId <= 0 || (executionTaskId != null && executionTaskId <= 0)
                || (status == Status.DISPATCHED) != (executionTaskId != null)) {
            throw new IllegalArgumentException("整书动作回执无效");
        }
    }

    /** DISPATCHED 必有执行任务；其余状态表示动作已在协调器内完成或停车，不再派生执行任务。 */
    public enum Status { DISPATCHED, FINISH_VERIFIED, APPLIED, WAITING_CONFIRMATION }
}
