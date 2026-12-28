package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.agent.BookReviewAgent;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.bookcreation.model.BookReviewTaskParams;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseHeartbeat;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelCalls;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelRefResolver;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeReviewService;

/**
 * L5 卷末审查 worker：领取 BOOK_REVIEW 执行任务 → 读取冻结输入 → 模型审查 → 写回版本化报告。
 * 失败语义与卷规划一致：可重试失败延迟重投，终态失败落审查行 FAILED 并唤醒父任务（不 trap 导演）。
 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookReviewWorker {

    /** LOG */
    private static final Logger LOG = LoggerFactory.getLogger(BookReviewWorker.class);
    /** KIND */
    private static final CreationTaskKind KIND = CreationTaskKind.BOOK_REVIEW;

    /** 执行 */
    private final BookCreationExecution executions;
    /** 评审 */
    private final BookVolumeReviewService reviews;
    /** 智能体 */
    private final BookReviewAgent agent;
    /** 心跳 */
    private final BookLeaseHeartbeat heartbeats;
    /** 模型调用 */
    private final BookModelCalls modelCalls;
    /** 用户模型引用解析（setter 注入；缺位保持平台路径） */
    private BookModelRefResolver modelRefs;

    public BookReviewWorker(BookCreationExecution executions, BookVolumeReviewService reviews,
                            BookReviewAgent agent, BookLeaseHeartbeat heartbeats, BookModelCalls modelCalls) {
        this.executions = executions;
        this.reviews = reviews;
        this.agent = agent;
        this.heartbeats = heartbeats;
        this.modelCalls = modelCalls;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setModelRefs(BookModelRefResolver modelRefs) {
        this.modelRefs = modelRefs;
    }

    /** 处理 */
    public void process(long taskId) {
        if (taskId <= 0) {
            return;
        }
        var claim = executions.claim(taskId, KIND);
        if (claim == null) {
            return;
        }
        long reviewId;
        try {
            reviewId = JsonUtil.fromJson(claim.params(), BookReviewTaskParams.class).reviewId();
        } catch (RuntimeException e) {
            LOG.warn("卷末审查任务参数无效 taskId={}", taskId, e);
            executions.fail(taskId, KIND, claim.generation(), "审查任务参数无效", "RESPONSE");
            return;
        }
        try (var watch = heartbeats.start(() -> executions.renew(claim, KIND))) {
            try {
                reviews.loadGenerating(reviewId);
                var input = reviews.reviewInput(reviewId);
                var modelRef = modelRefs == null ? null
                        : modelRefs.resolveForBook(claim.bookId(), CreationMode.STANDARD);
                var result = modelCalls.execute(claim, "BOOK_REVIEW", () -> agent.generate(input, modelRef));
                watch.check();
                reviews.finish(claim, reviewId, result);
            } catch (BookModelFailure failure) {
                watch.check();
                if (failure.scheduledAt() != null) {
                    executions.defer(claim, KIND, failure);
                } else {
                    reviews.fail(claim, reviewId,
                            failure.kind() == null ? "UPSTREAM" : failure.kind().name(), failure.getMessage());
                }
            } catch (BusinessException e) {
                watch.check();
                reviews.fail(claim, reviewId, "RESPONSE", e.getMessage());
            }
        } catch (BookLeaseLost ignored) {
            // 租约失效：恢复扫描重发，审查行保持 GENERATING 可重试。
        }
    }
}
