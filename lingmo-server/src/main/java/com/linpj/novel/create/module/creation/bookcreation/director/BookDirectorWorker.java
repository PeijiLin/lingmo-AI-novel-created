package com.linpj.novel.create.module.creation.bookcreation.director;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorDecision;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorTaskParams;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookDirectorStrategy;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseHeartbeat;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunEventPublisher;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelCalls;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;

/**
 * A2 导演回合 worker：领取执行任务 → 装配上下文 → 有界模型回合 → 提交决策。
 *
 * <p>模型调用不持数据库事务；提交事务复核黑板版本与输入指纹。失败分类沿用整书章级语义：
 * 可重试失败延迟重投，终态失败进入待处理（不静默切回工作流）。
 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookDirectorWorker {
    private static final Logger log = LoggerFactory.getLogger(BookDirectorWorker.class);
    /** KIND */
    private static final CreationTaskKind KIND = CreationTaskKind.BOOK_DIRECTOR;

    /** 执行 */
    private final BookCreationExecution executions;
    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;
    /** 上下文 */
    private final BookDirectorContextService contexts;
    /** 书籍导演策略 */
    private final BookDirectorStrategy strategy;
    /** 轮次 */
    private final BookDirectorRoundService rounds;
    /** 心跳 */
    private final BookLeaseHeartbeat heartbeats;
    /** 模型调用 */
    private final BookModelCalls modelCalls;
    /** 作者请求 */
    private final AuthorRequestService authorRequests;
    /** 整书 run 级 SSE 事件发布器（可选注入；未注入时不发布） */
    private BookRunEventPublisher eventPublisher;

    public BookDirectorWorker(BookCreationExecution executions, BookCreationRunMapper runs,
                              BookDirectorContextService contexts, BookDirectorStrategy strategy,
                              BookDirectorRoundService rounds, BookLeaseHeartbeat heartbeats,
                              BookModelCalls modelCalls, AuthorRequestService authorRequests) {
        this.executions = executions;
        this.runs = runs;
        this.contexts = contexts;
        this.strategy = strategy;
        this.rounds = rounds;
        this.heartbeats = heartbeats;
        this.modelCalls = modelCalls;
        this.authorRequests = authorRequests;
    }

    @Autowired(required = false)
    public void setEventPublisher(BookRunEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    /** 处理 */
    public void process(long taskId) {
        if (taskId <= 0) {
            return;
        }
        BookExecutionClaim claim = executions.claim(taskId, KIND);
        if (claim == null) {
            return;
        }
        var run = claim.runId() == null ? null : runs.find(claim.bookId(), claim.runId());
        if (run == null || !"RUNNING".equals(run.status()) || !"DECIDING".equals(run.waitingReason())) {
            rounds.discard(claim, "整书任务已不在决策中");
            return;
        }
        int round = roundOf(claim);
        try (var watch = heartbeats.start(() -> executions.renew(claim, KIND))) {
            BookDirectorDecision decision;
            try {
                var context = contexts.assemble(run, claim, authorRequests.pendingReply(run.id()));
                publishStage(run.id(), "STARTED", round);
                decision = modelCalls.execute(claim, "BOOK_DIRECTOR", () -> strategy.next(context));
            } catch (BookModelFailure failure) {
                watch.check();
                if (failure.scheduledAt() != null) {
                    executions.defer(claim, KIND, failure);
                } else {
                    // 契约/响应类失败允许自动再试一拍；鉴权/额度/预算类直接停车。
                    publishStage(run.id(), "FAILED", round);
                    rounds.markFailure(claim, failure.getMessage(),
                            failure.kind() == BookModelFailure.Kind.RESPONSE);
                }
                return;
            } catch (BusinessException e) {
                watch.check();
                publishStage(run.id(), "FAILED", round);
                rounds.markFailure(claim, e.getMessage(), false);
                return;
            }
            watch.check();
            rounds.commit(claim, decision);
            publishStage(run.id(), "COMPLETED", round);
        } catch (BookLeaseLost ignored) {
            // 租约过期后由协调器重发；决策 (run_id, round_no) 唯一，恢复不重复派发。
        }
    }

    private void publishStage(long runId, String status, int round) {
        if (eventPublisher == null) {
            return;
        }
        try {
            eventPublisher.publishStage(runId, null, 0, "DIRECTOR", status, round);
        } catch (RuntimeException e) {
            log.warn("发布 run={} DIRECTOR 阶段事件失败，已忽略: {}", runId, e.getMessage());
        }
    }

    private static int roundOf(BookExecutionClaim claim) {
        if (claim == null || claim.params() == null || claim.params().isBlank()) {
            return 0;
        }
        try {
            BookDirectorTaskParams params = JsonUtil.fromJson(claim.params(), BookDirectorTaskParams.class);
            return params == null ? 0 : params.round();
        } catch (RuntimeException ignored) {
            return 0;
        }
    }
}
