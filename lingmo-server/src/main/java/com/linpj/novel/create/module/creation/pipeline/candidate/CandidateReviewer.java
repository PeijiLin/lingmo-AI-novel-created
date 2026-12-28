package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.worldstate.rule.RuleChecker;
import org.springframework.dao.DataAccessException;

import java.util.Map;
import com.linpj.novel.create.module.creation.pipeline.budget.ChapterBudget;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.stage.ReviewDecisions;

/**
 * 候选评审簇（Task 8 自 CreationPipelineService 拆出）：候选链路的审查编排——
 * 检查点恢复优先（命中免调用模型）、未命中经 journal 录制评审并落账、
 * 确定性规则校验并入报告（阻塞置位会话 blocked 并强制不通过）。
 *
 * <p>异常口径与拆分前一致：账本层异常（BookModelFailure/BookLeaseLost/
 * DataAccessException/WaitingAuthorException）原样透传，由整书执行层按既有语义
 * 处理；其余运行时异常包装为 CandidateRejected。逻辑逐字迁移。
 */
public final class CandidateReviewer {

    /** 评审智能体 */
    private final CriticAgent criticAgent;
    /** 规则检查器 */
    private final RuleChecker ruleChecker;
    /** 检查点存储 */
    private final CandidateCheckpointStore checkpointStore;
    /** 规则检查轮次 */
    private final int ruleCheckRound;

    public CandidateReviewer(CriticAgent criticAgent, RuleChecker ruleChecker,
                             CandidateCheckpointStore checkpointStore, int ruleCheckRound) {
        this.criticAgent = criticAgent;
        this.ruleChecker = ruleChecker;
        this.checkpointStore = checkpointStore;
        this.ruleCheckRound = ruleCheckRound;
    }

    /** 评审候选 */
    public CriticAgent.ReviewResult reviewCandidate(String draft, ChapterOutline outline, int round,
                                                    CandidateSession candidate, StageUsage usage, ChapterBudget budget) {
        candidate.journal.renew();
        String inputHash = CandidateCheckpointStore.textHash(draft);
        var saved = candidate.journal.recover(StageCode.CRITIC, round, inputHash);
        ReviewReport restored = checkpointStore.restoreReview(saved, inputHash);
        CriticAgent.ReviewResult review;
        if (restored != null) {
            review = new CriticAgent.ReviewResult(restored, 0);
        } else {
            CandidateCheckpointStore.requireCandidateReviewBudget(budget);
            var criticContext = candidate.snapshot.critic(draft, outline);
            criticContext.setModelRef(candidate.modelRef);
            try {
                review = candidate.journal.model("CRITIC:" + round + ":" + inputHash,
                        () -> criticAgent.review(criticContext));
            } catch (BookModelFailure | BookLeaseLost | DataAccessException
                     | com.linpj.novel.create.module.creation.bookcreation.director.BookAgentStrictOutcomes.WaitingAuthorException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new CreationPipelineService.CandidateRejected("候选审查无法完成", e);
            }
            if (review == null || review.report() == null) {
                throw new CreationPipelineService.CandidateRejected("候选审查结果为空");
            }
            candidate.journal.write(StageCode.CRITIC, round, review.report(), review.tokens(), draft, inputHash);
        }
        var rules = checkRules(candidate, draft, outline);
        candidate.journal.write(StageCode.CRITIC, ruleCheckRound,
                Map.of("reviewRound", round, "blocking", rules.getBlocking(), "shadow", rules.getShadow(),
                        "executed", rules.getExecutedRules(), "failed", rules.getFailedRules()), 0, null, null);
        if (!rules.getFailedRules().isEmpty()) {
            throw new CreationPipelineService.CandidateRejected("候选规则校验无法完成");
        }
        candidate.blocked = rules.hasBlocking();
        ReviewReport report = ReviewDecisions.mergeRulesIntoReport(review.report(), rules.getBlocking());
        if (candidate.blocked) {
            report.setApproved(false);
        }
        usage.addTokens(review.tokens());
        usage.setStages(usage.getStages() + 1);
        return new CriticAgent.ReviewResult(report, review.tokens());
    }

    /** 检查规则 */
    private com.linpj.novel.create.module.worldstate.rule.RuleCheckResult checkRules(CandidateSession candidate, String draft, ChapterOutline outline) {
        try {
            return ruleChecker.check(candidate.snapshot.rules(draft, outline));
        } catch (RuntimeException e) {
            throw new CreationPipelineService.CandidateRejected("候选规则校验无法完成", e);
        }
    }
}
