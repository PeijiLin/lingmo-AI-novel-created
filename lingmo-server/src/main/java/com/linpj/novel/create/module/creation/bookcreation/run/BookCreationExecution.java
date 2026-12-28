package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.creation.mapper.CreationTaskMapper;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Objects;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;
import com.linpj.novel.create.module.creation.bookcreation.outbox.CreationOutbox;

/** 书籍创建执行类 */
@Service
public class BookCreationExecution {
    /** 任务 */
    private final CreationTaskMapper tasks;
    /** 发件箱 */
    private final CreationOutbox outbox;
    /** 最大值章节 */
    private final int maxChapters;

    /** 书籍创建执行 */
    public BookCreationExecution(CreationTaskMapper tasks, CreationOutbox outbox,
                                 @Value("${novel.book-creation.max-parallel-chapters:2}") int maxChapters) {
        this.tasks = tasks;
        this.outbox = outbox;
        if (maxChapters < 1) {
            throw new IllegalArgumentException("整书全局章节并发必须大于零");
        }
        this.maxChapters = maxChapters;
    }

    /** 在创建规划或改变父任务状态的同一事务内分配执行 ID 并登记消息。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public long enqueue(long planId, Long runId, CreationTaskKind kind, CreationMode quality,
                        String executionKey, Object params) {
        requireBookTask(kind);
        boolean planLevel = kind == CreationTaskKind.BOOK_PLANNING
                || kind == CreationTaskKind.BOOK_PLAN_EXTENSION
                || kind == CreationTaskKind.BOOK_BIBLE
                || kind == CreationTaskKind.BOOK_VOLUME_PLANNING;
        ThrowsUtils.throwIf(planId <= 0 || quality == null || executionKey == null || executionKey.isBlank()
                        || planLevel != (runId == null),
                ErrorCode.PARAMS_ERROR, "整书执行参数无效");
        Long taskId = tasks.allocateBookExecution(planId, runId, kind.name(), quality.name(), executionKey,
                JsonUtil.toJson(params == null ? Map.of() : params));
        if (taskId == null) {
            // A7 复跑：同执行键任务已存在（PENDING 或租约过期）时复用；同时重开 outbox，
            // 否则已投递过的消息不会重发，消费者永远看不到该任务。
            Long existing = tasks.findBookExecutionByKey(executionKey, kind.name());
            if (existing != null) {
                tasks.requeueBookExecution(existing);
                publish(existing, kind);
                outbox.reopen("book-execution:" + existing);
                return existing;
            }
        }
        ThrowsUtils.throwIf(taskId == null, ErrorCode.CONFLICT_ERROR, "整书执行请求与现有任务或规划不匹配");
        publish(taskId, kind);
        // 复用既有任务（allocate 的 DO UPDATE 分支）同样需要重开投递
        outbox.reopen("book-execution:" + taskId);
        return taskId;
    }

    /** 书级任务（设定集）：book_plan_id 可空，参数里带业务 ID。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public long enqueueBible(long bookId, long bibleId, CreationMode quality, String executionKey, Object params) {
        ThrowsUtils.throwIf(bookId <= 0 || bibleId <= 0 || quality == null || executionKey == null
                        || executionKey.isBlank(), ErrorCode.PARAMS_ERROR, "设定集执行参数无效");
        var payload = new java.util.HashMap<String, Object>();
        payload.put("bibleId", bibleId);
        if (params != null) {
            payload.put("context", JsonUtil.toJson(params));
        }
        Long taskId = tasks.allocateBookTask(bookId, CreationTaskKind.BOOK_BIBLE.name(), quality.name(),
                executionKey, JsonUtil.toJson(payload));
        if (taskId == null) {
            Long existing = tasks.findBookExecutionByKey(executionKey, CreationTaskKind.BOOK_BIBLE.name());
            if (existing != null) {
                tasks.requeueBookExecution(existing);
                publish(existing, CreationTaskKind.BOOK_BIBLE);
                outbox.reopen("book-execution:" + existing);
                return existing;
            }
        }
        ThrowsUtils.throwIf(taskId == null, ErrorCode.CONFLICT_ERROR, "设定集执行请求与现有任务不匹配");
        publish(taskId, CreationTaskKind.BOOK_BIBLE);
        outbox.reopen("book-execution:" + taskId);
        return taskId;
    }

    /** 声明 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BookExecutionClaim claim(long taskId, CreationTaskKind kind) {
        requireBookTask(kind);
        if (kind == CreationTaskKind.BOOK_CHAPTER) {
            if (tasks.lockBookChapterRun(taskId) == null) {
                return null;
            }
            lockChapterAdmission();
        }
        if (kind == CreationTaskKind.BOOK_EXTRACTION && tasks.lockBookExtractionRun(taskId) == null) {
            return null;
        }
        if (kind == CreationTaskKind.BOOK_DIRECTOR && tasks.lockBookDirectorRun(taskId) == null) {
            return null;
        }
        return tasks.claimBookExecution(taskId, kind.name(), maxChapters);
    }

    /** 锁定章节Admission */
    public void lockChapterAdmission() {
        tasks.lockBookChapterAdmission();
    }

    /** 续租 */
    public void renew(BookExecutionClaim claim, CreationTaskKind kind) {
        requireBookTask(kind);
        if (tasks.renewBookExecution(claim.taskId(), kind.name(), claim.generation()) != 1) {
            throw new BookLeaseLost();
        }
    }

    /** requeue */
    void requeue(long taskId, CreationTaskKind kind) {
        publish(taskId, kind);
        outbox.reopen("book-execution:" + taskId);
    }

    /** requeue手动章节 */
    void requeueManualChapter(long taskId, long runVersion) {
        outbox.enqueue("book-step:" + taskId + ":" + runVersion, CreationTaskKind.BOOK_CHAPTER.name(),
                String.valueOf(taskId), new Event(taskId));
    }

    /** A4：作者答复后重开被挂起的章节执行任务（租约已被 suspend 主动过期）。 */
    public void resumeSuspended(long taskId) {
        publish(taskId, CreationTaskKind.BOOK_CHAPTER);
        outbox.reopen("book-execution:" + taskId);
    }

    /** 任务参数 */
    public String taskParams(long taskId) {
        return tasks.bookExecutionParams(taskId);
    }

    /** A4：人工卡点挂起时主动过期租约，答复后由 resumeSuspended 重新可领取。 */
    public void expireLease(BookExecutionClaim claim) {
        if (tasks.expireBookLease(claim.taskId(), claim.generation()) != 1) {
            throw new BookLeaseLost();
        }
    }

    /** 发布 */
    private void publish(long taskId, CreationTaskKind kind) {
        outbox.enqueue("book-execution:" + taskId, kind.name(), String.valueOf(taskId), new Event(taskId));
    }

    /** 完成 */
    public void complete(long taskId, CreationTaskKind kind, long generation, Object result) {
        requireBookTask(kind);
        Objects.requireNonNull(result, "result");
        int written = tasks.completeBookExecution(taskId, kind.name(), generation, kind.resultType(),
                JsonUtil.toJson(result));
        ThrowsUtils.throwIf(written != 1, ErrorCode.CONFLICT_ERROR, "整书执行租约已失效或任务已结束");
    }

    /** 失败 */
    public boolean fail(long taskId, CreationTaskKind kind, long generation, String reason) {
        return fail(taskId, kind, generation, reason, null);
    }

    /** 失败 */
    public boolean fail(long taskId, CreationTaskKind kind, long generation, String reason, String failureCode) {
        requireBookTask(kind);
        return tasks.failBookExecution(taskId, kind.name(), generation, reason, failureCode) == 1;
    }

    /** defer */
    @Transactional
    public void defer(BookExecutionClaim claim, CreationTaskKind kind, BookModelFailure failure) {
        requireBookTask(kind);
        if (tasks.deferBookExecution(claim.taskId(), kind.name(), claim.generation(), failure.getMessage(),
                failure.kind().name(), Objects.requireNonNull(failure.scheduledAt())) != 1) {
            throw new BookLeaseLost();
        }
        outbox.schedule("book-retry:" + claim.taskId() + ":" + claim.generation(), kind.name(),
                Long.toString(claim.taskId()), new Event(claim.taskId()), failure.scheduledAt());
    }

    /** 确保书籍任务 */
    private static void requireBookTask(CreationTaskKind kind) {
        ThrowsUtils.throwIf(kind == null || kind == CreationTaskKind.LEGACY_CHAPTER,
                ErrorCode.PARAMS_ERROR, "任务类型无效");
    }

    /** 事件记录类 */
    private record Event(long taskId) {
    }
}
