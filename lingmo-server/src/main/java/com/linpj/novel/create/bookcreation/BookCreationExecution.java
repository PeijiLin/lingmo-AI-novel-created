package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.exception.ThrowsUtils;
import com.linpj.novel.create.mapper.novel.CreationTaskMapper;
import com.linpj.novel.create.pojo.pipeline.BookExecutionClaim;
import com.linpj.novel.create.pojo.pipeline.CreationMode;
import com.linpj.novel.create.pojo.pipeline.CreationTaskKind;
import com.linpj.novel.create.utils.JsonUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Objects;

@Service
public class BookCreationExecution {
    private final CreationTaskMapper tasks;
    private final CreationOutbox outbox;

    public BookCreationExecution(CreationTaskMapper tasks, CreationOutbox outbox) {
        this.tasks = tasks;
        this.outbox = outbox;
    }

    /** 在创建规划或改变父任务状态的同一事务内分配执行 ID 并登记消息。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public long enqueue(long planId, Long runId, CreationTaskKind kind, CreationMode quality,
                        String executionKey, Object params) {
        requireBookTask(kind);
        ThrowsUtils.throwIf(planId <= 0 || quality == null || executionKey == null || executionKey.isBlank()
                        || (kind == CreationTaskKind.BOOK_PLANNING) != (runId == null),
                ErrorCode.PARAMS_ERROR, "整书执行参数无效");
        Long taskId = tasks.allocateBookExecution(planId, runId, kind.name(), quality.name(), executionKey,
                JsonUtil.toJson(params == null ? Map.of() : params));
        ThrowsUtils.throwIf(taskId == null, ErrorCode.CONFLICT_ERROR, "整书执行请求与现有任务或规划不匹配");
        outbox.enqueue("book-execution:" + taskId, kind.name(), String.valueOf(taskId), new Event(taskId));
        return taskId;
    }

    public BookExecutionClaim claim(long taskId, CreationTaskKind kind) {
        requireBookTask(kind);
        return tasks.claimBookExecution(taskId, kind.name());
    }

    public void complete(long taskId, CreationTaskKind kind, long generation, Object result) {
        requireBookTask(kind);
        Objects.requireNonNull(result, "result");
        int written = tasks.completeBookExecution(taskId, kind.name(), generation, kind.resultType(),
                JsonUtil.toJson(result));
        ThrowsUtils.throwIf(written != 1, ErrorCode.CONFLICT_ERROR, "整书执行租约已失效或任务已结束");
    }

    public boolean fail(long taskId, CreationTaskKind kind, long generation, String reason) {
        requireBookTask(kind);
        return tasks.failBookExecution(taskId, kind.name(), generation, reason) == 1;
    }

    private static void requireBookTask(CreationTaskKind kind) {
        ThrowsUtils.throwIf(kind == null || kind == CreationTaskKind.LEGACY_CHAPTER,
                ErrorCode.PARAMS_ERROR, "任务类型无效");
    }

    private record Event(long taskId) {
    }
}
