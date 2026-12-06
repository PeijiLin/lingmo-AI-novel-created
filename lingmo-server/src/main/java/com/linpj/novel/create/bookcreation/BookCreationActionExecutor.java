package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.mapper.novel.BookCreationRunMapper;
import com.linpj.novel.create.pojo.pipeline.ActionReceipt;
import com.linpj.novel.create.pojo.pipeline.ActionReceipt.Status;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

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
    private final BookChapterExecutionService chapters;
    private final BookRunRevisionService revisions;
    private final AuthorRequestService authorRequests;
    private final BookCreationRunMapper runs;

    public BookCreationActionExecutor(BookChapterExecutionService chapters, BookRunRevisionService revisions,
                                      AuthorRequestService authorRequests, BookCreationRunMapper runs) {
        this.chapters = chapters;
        this.revisions = revisions;
        this.authorRequests = authorRequests;
        this.runs = runs;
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
            case REWRITE_CHAPTER -> rewrite(action);
            case REVIEW_RANGE, PROPOSE_PLAN_CHANGE, ASK_AUTHOR ->
                    new ActionReceipt(action.actionId(), action.bookRunId(), null, Status.WAITING_CONFIRMATION);
        };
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
