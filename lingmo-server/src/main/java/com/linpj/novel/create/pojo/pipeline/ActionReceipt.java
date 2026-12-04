package com.linpj.novel.create.pojo.pipeline;

import java.util.Objects;
import java.util.UUID;

public record ActionReceipt(UUID actionId, long bookRunId, Long executionTaskId, Status status) {
    public ActionReceipt {
        Objects.requireNonNull(actionId, "actionId");
        Objects.requireNonNull(status, "status");
        if (bookRunId <= 0 || (executionTaskId != null && executionTaskId <= 0)
                || (status == Status.DISPATCHED) != (executionTaskId != null)) {
            throw new IllegalArgumentException("整书动作回执无效");
        }
    }

    public enum Status { DISPATCHED, FINISH_VERIFIED }
}
