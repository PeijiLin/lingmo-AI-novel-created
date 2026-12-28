package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.pipeline.model.ActionReceipt;
import com.linpj.novel.create.module.creation.pipeline.model.ActionReceipt.Status;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookChapterExecutionService;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeReviewService;

/**
 * 统一动作执行器：只接收服务端校验后的动作，同一事务内完成副作用。
 *
 * <p>A2/A4 落地：派发章节子任务（GENERATE_NEXT）、范围完成回执（FINISH）、章卡细化
 * （REFINE_CHAPTER）、授权后的定向重写（REWRITE_CHAPTER）；问询/规划变更返回
 * WAITING_CONFIRMATION 回执，由协调器落请求/提案并停车。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookCreationActionExecutor {
    /** 章节 */
    private final BookChapterExecutionService chapters;
    /** 修订号 */
    private final BookRunRevisionService revisions;
    /** 作者请求 */
    private final AuthorRequestService authorRequests;
    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;
    /** 评审 */
    private final BookVolumeReviewService reviews;

    public BookCreationActionExecutor(BookChapterExecutionService chapters, BookRunRevisionService revisions,
                                      AuthorRequestService authorRequests, BookCreationRunMapper runs,
                                      BookVolumeReviewService reviews) {
        this.chapters = chapters;
        this.revisions = revisions;
        this.authorRequests = authorRequests;
        this.runs = runs;
        this.reviews = reviews;
    }

    /** 执行 */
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
            case REWRITE_CHAPTER -> rewrite(action);
            case REVIEW_RANGE -> review(action);
            case PROPOSE_PLAN_CHANGE, ASK_AUTHOR ->
                    new ActionReceipt(action.actionId(), action.bookRunId(), null, Status.WAITING_CONFIRMATION);
        };
    }

    /**
     * L5 卷末审查：建版本化审查任务并异步执行（指纹未变时复用既有报告直接回 APPLIED）；
     * 父任务经 WAITING_CHILD 等待，审查完成后由推进器唤醒导演续回合。
     */
    private ActionReceipt review(ValidatedCreationAction action) {
        var run = runs.lock(action.bookRunId());
        if (run == null) {
            throw new com.linpj.novel.create.common.exception.BusinessException(
                    com.linpj.novel.create.common.exception.ErrorCode.CONFLICT_ERROR, "整书任务不存在");
        }
        var created = reviews.createForDirector(run, action.targetRange(), action.actionId().toString());
        return created.reused()
                ? new ActionReceipt(action.actionId(), action.bookRunId(), null, Status.APPLIED)
                : new ActionReceipt(action.actionId(), action.bookRunId(), created.executionTaskId(), Status.DISPATCHED);
    }

    /**
     * 定向重写：只有作者已批准、且目标候选仍是当前候选时才真正执行一次；
     * 否则交回协调器创建重写授权请求。
     */
    private ActionReceipt rewrite(ValidatedCreationAction action) {
        String chapterKey = action.targetChapterKey() == null ? null : action.targetChapterKey().toString();
        var run = runs.lock(action.bookRunId());
        var rows = run == null ? null : runs.chapters(run.id());
        var chapter = rows == null || chapterKey == null ? null
                : rows.stream().filter(row -> chapterKey.equals(row.chapterKey())).findFirst().orElse(null);
        long candidateId = chapter == null || chapter.candidateId() == null ? -1L : chapter.candidateId();
        if (candidateId <= 0 || !authorRequests.approvedRewrite(action.bookRunId(), chapterKey, candidateId)) {
            return new ActionReceipt(action.actionId(), action.bookRunId(), null, Status.WAITING_CONFIRMATION);
        }
        String feedback = action.payload() == null || !action.payload().has("feedback")
                ? "" : action.payload().get("feedback").getAsString();
        revisions.rewriteForDirector(run, chapterKey, candidateId, feedback);
        return new ActionReceipt(action.actionId(), action.bookRunId(), null, Status.APPLIED);
    }
}
