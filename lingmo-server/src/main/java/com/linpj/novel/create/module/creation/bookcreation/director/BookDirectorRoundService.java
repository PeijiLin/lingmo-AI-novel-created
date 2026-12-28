package com.linpj.novel.create.module.creation.bookcreation.director;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper.NewDecision;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper.Row;
import com.linpj.novel.create.module.creation.pipeline.model.ActionReceipt;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationAction;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorDecision;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorTaskParams;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

import static com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService.conflict;
import static com.linpj.novel.create.module.creation.bookcreation.run.BookRunAdvancer.requireWrite;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationActionExecutor;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationActionValidator;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;
import com.linpj.novel.create.module.creation.bookcreation.plan.PlanProposalService;
import com.linpj.novel.create.module.creation.bookcreation.run.ValidatedCreationAction;

/**
 * A2 导演回合提交：锁父任务 → 复核依据 → 校验动作 → 落决策(+子任务) → 迁移状态 → 完成任务 → outbox。
 *
 * <p>一拍一行且 `(run_id, round_no)` 唯一：重投先查既有决策直接返回，杀进程恢复不会重复派发。
 * 依据过期（黑板版本/指纹变化、任务已不在决策中）只落 OBSOLETE 审计与用量，不重开调度。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookDirectorRoundService {
    /** KIND */
    static final CreationTaskKind KIND = CreationTaskKind.BOOK_DIRECTOR;

    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;
    /** 决策 */
    private final BookDirectorDecisionMapper decisions;
    /** 上下文 */
    private final BookDirectorContextService contexts;
    /** 校验器 */
    private final BookCreationActionValidator validator;
    /** 执行器 */
    private final BookCreationActionExecutor executor;
    /** 执行 */
    private final BookCreationExecution executions;
    /** 唤醒 */
    private final BookRunWakeup wakeup;
    /** 作者请求 */
    private final AuthorRequestService authorRequests;
    /** 计划提议 */
    private final PlanProposalService planProposals;
    /** 进度 */
    private final BookDirectorProgressService progress;

    public BookDirectorRoundService(BookCreationRunMapper runs, BookDirectorDecisionMapper decisions,
                                    BookDirectorContextService contexts, BookCreationActionValidator validator,
                                    BookCreationActionExecutor executor, BookCreationExecution executions,
                                    BookRunWakeup wakeup, AuthorRequestService authorRequests,
                                    PlanProposalService planProposals, BookDirectorProgressService progress) {
        this.runs = runs;
        this.decisions = decisions;
        this.contexts = contexts;
        this.validator = validator;
        this.executor = executor;
        this.executions = executions;
        this.wakeup = wakeup;
        this.authorRequests = authorRequests;
        this.planProposals = planProposals;
        this.progress = progress;
    }

    /** 结果记录类 */
    public record Outcome(long decisionId, String status, Long childTaskId) {}

    record Binding(int round, long blackboardRevision) {}

    record DirectorResult(long decisionId, int round, String action, String status, String targetChapterKey,
                          Long childTaskId, String detail) {}

    record Discarded(String detail) {}

    /** 绑定 */
    static Binding binding(String params) {
        try {
            var parsed = JsonUtil.fromJson(params, BookDirectorTaskParams.class);
            if (parsed == null) {
                throw new IllegalArgumentException();
            }
            return new Binding(parsed.round(), parsed.blackboardRevision());
        } catch (RuntimeException e) {
            throw conflict("导演任务参数无效");
        }
    }

    /** commit */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Outcome commit(BookExecutionClaim claim, BookDirectorDecision proposal) {
        Objects.requireNonNull(proposal, "proposal");
        Binding binding = binding(claim.params());
        Row existing = decisions.findByRound(claim.runId(), binding.round());
        if (existing != null) {
            return new Outcome(existing.id(), existing.status(), existing.childTaskId());
        }
        Run run = runs.lock(claim.runId());
        if (run == null) {
            throw conflict("整书任务不存在");
        }
        var context = contexts.assemble(run, claim, authorRequests.pendingReply(run.id()));
        if (!"RUNNING".equals(run.status()) || !"DECIDING".equals(run.waitingReason())) {
            return recordObsolete(run, claim, binding, proposal, "整书任务已不在决策中");
        }
        if (proposal.expectedBlackboardRevision() != context.blackboardRevision()
                || !context.inputFingerprint().equals(proposal.inputFingerprint())) {
            return recordObsolete(run, claim, binding, proposal, "整书决策依据已过期");
        }
        UUID actionId = actionId(run.id(), binding.round());
        ValidatedCreationAction action;
        try {
            action = validator.validate(context, proposal, actionId);
        } catch (BusinessException e) {
            return recordRejected(run, claim, binding, proposal, e.getMessage());
        }
        ActionReceipt receipt = executor.execute(action);
        long decisionId = insertDecision(claim, binding, actionId, proposal, receipt, receipt.status().name(), null);
        apply(run, claim, binding, action, receipt, decisionId, proposal);
        // 本决策已基于答复做出：答复只消费一次（OBSOLETE/REJECTED 不消费，留给下一回合）。
        authorRequests.consume(run.id());
        executions.complete(claim.taskId(), KIND, claim.generation(), new DirectorResult(decisionId,
                binding.round(), action.action().name(), receipt.status().name(),
                action.targetChapterKey() == null ? null : action.targetChapterKey().toString(),
                receipt.executionTaskId(), proposal.reason()));
        return new Outcome(decisionId, receipt.status().name(), receipt.executionTaskId());
    }

    /** 无模型调用可审计时的收尾：完成任务并消耗本回合，必要时把 PAUSING 落到 PAUSED。 */
    @Transactional
    public void discard(BookExecutionClaim claim, String detail) {
        Binding binding = binding(claim.params());
        Run run = runs.lock(claim.runId());
        if (decisions.findByRound(claim.runId(), binding.round()) == null) {
            insertSynthetic(claim, binding, "FAILED", detail);
        }
        executions.complete(claim.taskId(), KIND, claim.generation(), new Discarded(detail));
        if (run != null && "PAUSING".equals(run.status())) {
            transition(run, "PAUSED", null, null);
        }
    }

    /**
     * 回合模型/契约失败后的停车：失败任务、消耗本回合（落 FAILED 决策）、进入待处理。
     * 回合号含失败拍，恢复后从下一回合重新决策，不重复使用已终结的执行任务。
     */
    @Transactional
    public void markFailure(BookExecutionClaim claim, String detail, boolean retryable) {
        Binding binding = binding(claim.params());
        Run run = runs.lock(claim.runId());
        if (!executions.fail(claim.taskId(), KIND, claim.generation(), detail, "RESPONSE")) {
            throw new BookLeaseLost();
        }
        if (decisions.findByRound(claim.runId(), binding.round()) == null) {
            insertSynthetic(claim, binding, "FAILED", detail);
        }
        if (run == null) {
            return;
        }
        // A5：失败拍已入账，熔断从持久账本推导（恢复不重置）。
        String violation = progress.violation(claim.runId());
        if ("RUNNING".equals(run.status())) {
            if (retryable && violation == null) {
                requireWrite(runs.transition(run.id(), run.version(), "QUEUED", null, null));
                wakeup.afterTransition(run.id(), run.version() + 1);
            } else {
                requireWrite(runs.transition(run.id(), run.version(), "NEEDS_ATTENTION", null,
                        violation == null ? detail : violation));
            }
        } else if ("PAUSING".equals(run.status())) {
            requireWrite(runs.transition(run.id(), run.version(), "PAUSED", null, detail));
        }
    }

    /** 记录Obsolete */
    private Outcome recordObsolete(Run run, BookExecutionClaim claim, Binding binding,
                                   BookDirectorDecision proposal, String detail) {
        UUID actionId = actionId(run.id(), binding.round());
        long decisionId = insertDecision(claim, binding, actionId, proposal, null, "OBSOLETE", detail);
        executions.complete(claim.taskId(), KIND, claim.generation(), new DirectorResult(decisionId,
                binding.round(), actionName(proposal), "OBSOLETE", targetKey(proposal), null, detail));
        if ("RUNNING".equals(run.status()) && "DECIDING".equals(run.waitingReason())) {
            transition(run, "QUEUED", null, null);
            wakeup.afterTransition(run.id(), run.version() + 1);
        } else if ("PAUSING".equals(run.status())) {
            wakeup.afterChild(run.id(), claim.taskId());
        }
        return new Outcome(decisionId, "OBSOLETE", null);
    }

    /** 记录已拒绝 */
    private Outcome recordRejected(Run run, BookExecutionClaim claim, Binding binding,
                                   BookDirectorDecision proposal, String message) {
        UUID actionId = actionId(run.id(), binding.round());
        long decisionId = insertDecision(claim, binding, actionId, proposal, null, "REJECTED", message);
        if (!executions.fail(claim.taskId(), KIND, claim.generation(), message, "RESPONSE")) {
            throw new BookLeaseLost();
        }
        if ("RUNNING".equals(run.status())) {
            transition(run, "NEEDS_ATTENTION", null, message);
        }
        return new Outcome(decisionId, "REJECTED", null);
    }

    /** 应用 */
    private void apply(Run run, BookExecutionClaim claim, Binding binding, ValidatedCreationAction action,
                       ActionReceipt receipt, long decisionId, BookDirectorDecision proposal) {
        switch (receipt.status()) {
            case DISPATCHED -> {
                if (action.chapter() != null) {
                    requireWrite(runs.markRunning(run.id(), action.chapter().chapterKey().toString(),
                            receipt.executionTaskId()));
                }
                transition(run, "RUNNING", "WAITING_CHILD", null);
            }
            case FINISH_VERIFIED -> transition(run, "READY", null, null);
            case APPLIED -> {
                requireWrite(runs.bumpBlackboard(run.id()));
                transition(run, "QUEUED", null, null);
                wakeup.afterTransition(run.id(), run.version() + 1);
            }
            case WAITING_CONFIRMATION -> {
                if (action.action() == BookCreationAction.ASK_AUTHOR
                        || action.action() == BookCreationAction.REWRITE_CHAPTER) {
                    authorRequests.createFromDirector(run, decisionId, claim.taskId(), binding.round(), action,
                            proposal.inputFingerprint());
                } else if (action.action() == BookCreationAction.PROPOSE_PLAN_CHANGE) {
                    planProposals.createFromDirector(run, decisionId, binding.round(), action, proposal.reason());
                }
                transition(run, "WAITING_CONFIRMATION", waitingReason(action.action()), null);
            }
        }
    }

    /** 插入决策 */
    private long insertDecision(BookExecutionClaim claim, Binding binding, UUID actionId,
                                BookDirectorDecision proposal, ActionReceipt receipt, String status, String detail) {
        var usage = decisions.usageOfTask(claim.taskId());
        var range = proposal.targetRange();
        Long id = decisions.insert(new NewDecision(claim.runId(), binding.round(), claim.taskId(),
                actionId.toString(), actionName(proposal), targetKey(proposal),
                range == null ? null : range.start(), range == null ? null : range.end(),
                proposal.candidateRevision(), Objects.toString(proposal.reason(), ""),
                JsonUtil.toJson(proposal.evidenceIds()),
                proposal.payload() == null ? null : proposal.payload().toString(),
                Objects.toString(proposal.inputFingerprint(), ""), proposal.expectedBlackboardRevision(), status,
                receipt == null ? null : receipt.executionTaskId(),
                usage == null ? null : usage.input(), usage == null ? null : usage.output(),
                usage == null ? null : usage.total(), detail));
        if (id != null) {
            return id;
        }
        Row existing = decisions.findByRound(claim.runId(), binding.round());
        if (existing == null) {
            throw new IllegalStateException("导演决策未写入");
        }
        return existing.id();
    }

    /** 插入Synthetic */
    private void insertSynthetic(BookExecutionClaim claim, Binding binding, String status, String detail) {
        var usage = decisions.usageOfTask(claim.taskId());
        decisions.insert(new NewDecision(claim.runId(), binding.round(), claim.taskId(),
                actionId(claim.runId(), binding.round()).toString(), "UNKNOWN", null, null, null, null,
                Objects.toString(detail, ""), "[]", null, "", binding.blackboardRevision(), status, null,
                usage == null ? null : usage.input(), usage == null ? null : usage.output(),
                usage == null ? null : usage.total(), detail));
    }

    /** 动作ID */
    private static UUID actionId(long runId, int round) {
        return UUID.nameUUIDFromBytes(("book-director:" + runId + ":" + round).getBytes(StandardCharsets.UTF_8));
    }

    /** 动作名称 */
    private static String actionName(BookDirectorDecision proposal) {
        return proposal.action() == null ? "UNKNOWN" : proposal.action().name();
    }

    /** 目标键 */
    private static String targetKey(BookDirectorDecision proposal) {
        return proposal.targetChapterKey() == null ? null : proposal.targetChapterKey().toString();
    }

    /** 等待中原因 */
    private static String waitingReason(BookCreationAction action) {
        return switch (action) {
            case REWRITE_CHAPTER -> "REWRITE_AUTHORIZATION";
            case REVIEW_RANGE -> "REVIEW_PENDING";
            case PROPOSE_PLAN_CHANGE -> "PLAN_CHANGE";
            case ASK_AUTHOR -> "AUTHOR_QUESTION";
            default -> null;
        };
    }

    /** 流转 */
    private void transition(Run run, String status, String reason, String detail) {
        requireWrite(runs.transition(run.id(), run.version(), status, reason, detail));
    }
}
