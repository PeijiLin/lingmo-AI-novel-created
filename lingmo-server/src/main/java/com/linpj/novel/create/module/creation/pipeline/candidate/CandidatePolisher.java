package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.agent.PolisherAgent;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.DraftTextSanitizer;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;

import java.util.Map;
import com.linpj.novel.create.module.creation.pipeline.budget.BudgetLevel;
import com.linpj.novel.create.module.creation.pipeline.budget.ChapterBudget;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/**
 * 候选润色簇（Task 8 自 CreationPipelineService 拆出，L6）：润色 → Critic 复核，
 * 未通过或失败回退原稿（与主流水线同语义，均走候选 journal 落账）；
 * 预算触顶（L3）直接跳过并标记降级；润色检查点恢复优先免重复调用。
 * 账本层异常透传、普通失败回退——逻辑与拆分前逐字一致。
 */
public final class CandidatePolisher {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(CandidatePolisher.class);

    /** 润色器智能体 */
    private final PolisherAgent polisherAgent;
    /** 评审智能体 */
    private final CriticAgent criticAgent;
    /** 润色校验轮次 */
    private final int polishVerifyRound;

    public CandidatePolisher(PolisherAgent polisherAgent, CriticAgent criticAgent, int polishVerifyRound) {
        this.polisherAgent = polisherAgent;
        this.criticAgent = criticAgent;
        this.polishVerifyRound = polishVerifyRound;
    }

    /** L6 Polisher（候选版）：润色→Critic 复核，未通过或失败回退原稿；预算触顶（L3）直接跳过。 */
    public PolishedDraft polishCandidate(CreationMode mode, DraftOutcome draft, ChapterOutline outline,
                                         CandidateSession candidate, StageUsage usage, ChapterBudget budget) {
        var fallback = new PolishedDraft(draft.draft(), null, false);
        if (mode != CreationMode.REFINED && mode != CreationMode.PRECISE) {
            return fallback;
        }
        if (budget != null && budget.level().atLeast(BudgetLevel.L3)) {
            budget.markDegraded();
            return fallback;
        }
        String inputHash = CandidateCheckpointStore.textHash(draft.draft());
        String polishedText = null;
        var saved = candidate.journal.recover(StageCode.POLISHING, 1, inputHash);
        if (saved != null) {
            try {
                var artifact = JsonUtil.fromJson(saved.artifact(), Map.class);
                Object text = artifact == null ? null : artifact.get("text");
                if (text instanceof String value && CandidateCheckpointStore.textHash(value).equals(saved.checkedHash())
                        && !ChapterText.isEmpty(value)) {
                    polishedText = value;
                }
            } catch (RuntimeException ignored) {
                polishedText = null;
            }
        }
        if (polishedText == null) {
            PolisherAgent.PolishResult result;
            try {
                result = candidate.journal.model("POLISHING:1:" + inputHash,
                        () -> polisherAgent.polish(draft.draft(), candidate.snapshot.style(),
                                candidate.modelRef, chunk -> { }));
            } catch (BookModelFailure | BookLeaseLost | DataAccessException
                     | com.linpj.novel.create.module.creation.bookcreation.director.BookAgentStrictOutcomes.WaitingAuthorException e) {
                throw e;
            } catch (RuntimeException e) {
                log.warn("候选 Polisher 失败，降级采用原稿: {}", e.getMessage());
                return fallback;
            }
            if (result == null || ChapterText.isEmpty(result.text())) {
                return fallback;
            }
            polishedText = DraftTextSanitizer.clean(result.text());
            candidate.journal.write(StageCode.POLISHING, 1, Map.of("text", polishedText),
                    result.tokens(), polishedText, inputHash);
            usage.addTokens(result.tokens());
            usage.setStages(usage.getStages() + 1);
        }
        CriticAgent.ReviewResult verify;
        final String polishedFinal = polishedText;
        var verifyContext = candidate.snapshot.critic(polishedFinal, outline);
        verifyContext.setModelRef(candidate.modelRef);
        try {
            verify = candidate.journal.model("CRITIC:POLISH_VERIFY:" + inputHash,
                    () -> criticAgent.verifyPolish(verifyContext, draft.draft()));
        } catch (BookModelFailure | BookLeaseLost | DataAccessException
                 | com.linpj.novel.create.module.creation.bookcreation.director.BookAgentStrictOutcomes.WaitingAuthorException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("候选润色复核失败，回退原稿: {}", e.getMessage());
            return fallback;
        }
        if (verify == null || verify.report() == null) {
            return fallback;
        }
        candidate.journal.write(StageCode.CRITIC, polishVerifyRound, verify.report(),
                verify.tokens(), polishedText, "verify:" + inputHash);
        usage.addTokens(verify.tokens());
        usage.setStages(usage.getStages() + 1);
        if (!verify.report().isApproved()) {
            return fallback;
        }
        return new PolishedDraft(polishedText, verify.report(), true);
    }
}
