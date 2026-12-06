package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.pojo.pipeline.ActionReceipt;
import com.linpj.novel.create.pojo.pipeline.ActionReceipt.Status;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 统一动作执行器：只接收服务端校验后的动作，同一事务内完成副作用。
 *
 * <p>A2 落地三类副作用：派发章节子任务（GENERATE_NEXT）、范围完成回执（FINISH）、
 * 章卡细化（REFINE_CHAPTER）；其余四个动作返回 WAITING_CONFIRMATION 回执，
 * 由协调器停车到对应等待原因，后续里程碑接管（A4 提案/作者请求、L5 审查）。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookCreationActionExecutor {
    private final BookChapterExecutionService chapters;

    public BookCreationActionExecutor(BookChapterExecutionService chapters) {
        this.chapters = chapters;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public ActionReceipt execute(ValidatedCreationAction action) {
        return switch (action.action()) {
            case GENERATE_NEXT -> {
                var chapter = action.chapter();
                long taskId = chapters.dispatch(action.bookRunId(), chapter.chapterKey(), chapter.nextAttempt());
                yield new ActionReceipt(action.actionId(), action.bookRunId(), taskId, Status.DISPATCHED);
            }
            case FINISH -> new ActionReceipt(action.actionId(), action.bookRunId(), null, Status.FINISH_VERIFIED);
            case REFINE_CHAPTER -> {
                chapters.refineCard(action.bookRunId(), action.targetChapterKey(), action.payload());
                yield new ActionReceipt(action.actionId(), action.bookRunId(), null, Status.APPLIED);
            }
            case REWRITE_CHAPTER, REVIEW_RANGE, PROPOSE_PLAN_CHANGE, ASK_AUTHOR ->
                    new ActionReceipt(action.actionId(), action.bookRunId(), null, Status.WAITING_CONFIRMATION);
        };
    }
}
