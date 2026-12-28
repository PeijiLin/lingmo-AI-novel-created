package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.DraftTextSanitizer;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;

import java.util.Map;
import com.linpj.novel.create.module.creation.pipeline.budget.BudgetGuard;
import com.linpj.novel.create.module.creation.pipeline.budget.BudgetLevel;
import com.linpj.novel.create.module.creation.pipeline.budget.ChapterBudget;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.ProgressEmitter;
import com.linpj.novel.create.module.creation.pipeline.stage.ReviewDecisions;
import com.linpj.novel.create.module.creation.pipeline.stage.StageArtifactStore;
import com.linpj.novel.create.module.creation.pipeline.stage.WriterRetryExecutor;

/**
 * 候选轮次主循环（Task 8 自 CreationPipelineService 拆出）：候选链路的写作-评审
 * 重写回路（含 L6 PRECISE 首轮双稿择优与预算分级降级）。写作经 CandidateGate、
 * 评审经 CandidateReviewer、检查点经 CandidateCheckpointStore，本类只编排轮次
 * 与预算分级语义。逻辑与拆分前逐字一致。
 */
public final class CandidateRoundRunner {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(CandidateRoundRunner.class);

    /** Dual结果记录类 */
    private record DualOutcome(String text, ReviewReport review) {}

    /** 候选门禁 */
    private final CandidateGate candidateGate;
    /** 候选Reviewer类 */
    private final CandidateReviewer candidateReviewer;
    /** 检查点存储 */
    private final CandidateCheckpointStore checkpointStore;
    /** 写作者智能体 */
    private final WriterAgent writerAgent;
    /** 精确已拒绝轮次 */
    private final int preciseRejectedRound;
    /** 精确Winner轮次 */
    private final int preciseWinnerRound;
    /** 是否partial恢复执行 */
    private final boolean partialResume;

    /** 构造轮次编排器（旧签名委托 partialResume=false，行为与改造前一致） */
    public CandidateRoundRunner(CandidateGate candidateGate, CandidateReviewer candidateReviewer,
                                CandidateCheckpointStore checkpointStore, WriterAgent writerAgent,
                                int preciseRejectedRound, int preciseWinnerRound) {
        this(candidateGate, candidateReviewer, checkpointStore, writerAgent,
                preciseRejectedRound, preciseWinnerRound, false);
    }

    /** 带断点续写开关的构造（开关为部署值，由 CreationPipelineService 注入） */
    public CandidateRoundRunner(CandidateGate candidateGate, CandidateReviewer candidateReviewer,
                                CandidateCheckpointStore checkpointStore, WriterAgent writerAgent,
                                int preciseRejectedRound, int preciseWinnerRound, boolean partialResume) {
        this.candidateGate = candidateGate;
        this.candidateReviewer = candidateReviewer;
        this.checkpointStore = checkpointStore;
        this.writerAgent = writerAgent;
        this.preciseRejectedRound = preciseRejectedRound;
        this.preciseWinnerRound = preciseWinnerRound;
        this.partialResume = partialResume;
    }

    /** 运行候选轮次 */
    public DraftOutcome runCandidateRounds(PipelineRequest request, long taskId, ProgressEmitter emitter,
                                           StageUsage usage, ChapterOutline outline, ChapterBudget budget,
                                           CandidateSession candidate, CreationMode mode) {
        var writerContext = candidate.snapshot.writer(outline);
        writerContext.setModelRef(candidate.modelRef);
        var rewrite = candidate.snapshot.rewriteSource();
        ReviewReport authorFeedback = rewrite == null ? null : ReviewDecisions.authorFeedback(rewrite.feedback());
        String draft = null;
        ReviewReport review = null;
        int adoptedRound = 0;
        int startRound = 1;
        // L6 PRECISE：首轮双稿择优（顺序双变体 + 检查点去重；主流水线为并行，候选路径以确定性换简洁）。
        // 预算 L1+ 关双稿降级单稿、L3 跳过双评保序取 A，与主流水线同语义；双稿失败（非严格类）降级单稿。
        if (mode == CreationMode.PRECISE && rewrite == null) {
            if (budget != null && budget.level().atLeast(BudgetLevel.L1)) {
                log.warn("预算预警（L1+）：候选 PRECISE 关闭双稿，降级单稿链路: taskId={}", taskId);
                budget.markDegraded();
            } else {
                try {
                    var dual = runPreciseDualRound(candidate, writerContext, outline, usage, budget, taskId);
                    draft = dual.text();
                    review = dual.review();
                    adoptedRound = 1;
                    startRound = 2;
                } catch (BookModelFailure | BookLeaseLost | DataAccessException
                         | com.linpj.novel.create.module.creation.bookcreation.director.BookAgentStrictOutcomes.WaitingAuthorException e) {
                    throw e;
                } catch (RuntimeException e) {
                    log.warn("候选 PRECISE 双稿失败，降级单稿: {}", e.getMessage());
                    draft = null;
                    review = null;
                    adoptedRound = 0;
                    startRound = 1;
                }
            }
        }
        for (int round = startRound; round <= request.getMaxRewriteRounds() + 1; round++) {
            int revision = round - 1;
            if (review != null && (review.isApproved() || !ReviewDecisions.shouldRewrite(review, revision, false))) {
                break;
            }
            String inputDraft = round == 1 && rewrite != null ? rewrite.text() : draft;
            ReviewReport inputReview = round == 1 && rewrite != null ? authorFeedback : review;
            String inputHash = CandidateCheckpointStore.writingInputHash(inputDraft, inputReview);
            String restored = checkpointStore.recoverWriting(candidate.journal, round, inputHash);
            // 跨代断点续写只做第 1 轮：整稿检查点未命中时查 WRITING:93 半截稿（重写轮输入含内存原稿无法重建指纹，不跨代）
            String partial = restored == null && round == 1 && partialResume
                    ? checkpointStore.recoverPartialWriting(candidate.journal, inputHash,
                            WriterRetryExecutor.MIN_PARTIAL_CHARS)
                    : null;
            if (restored == null && partial != null) {
                BudgetGuard.guardForGeneration(budget, taskId, "候选断点续写");
                // Gate 已以 resume=partial 落本轮检查点，这里不再 save（防同一稿重复记账）
                var resumed = candidateGate.resumeCandidateWriting(writerContext, emitter, partial,
                        inputHash, candidate, round);
                usage.addTokens(resumed.tokens());
                draft = resumed.text();
            } else if (restored == null) {
                BudgetGuard.guardForGeneration(budget, taskId, "候选写作");
                if (revision > 0 && budget.level().atLeast(BudgetLevel.L2)
                        && (revision > 1 || !ReviewDecisions.shouldRewrite(review, revision, true) || budget.level().atLeast(BudgetLevel.L3))) {
                    if (budget.level().atLeast(BudgetLevel.L3)) {
                        budget.markDegraded();
                    }
                    break;
                }
                var written = candidateGate.writeCandidate(writerContext, emitter, inputReview, inputDraft, candidate, round, inputHash);
                checkpointStore.saveCandidateWriting(candidate.journal, round, written, inputHash);
                usage.addTokens(written.tokens());
                draft = written.text();
            } else {
                draft = restored;
            }
            // 装配清单旁路落盘（恢复稿路径 manifest 为空自动跳过）
            StageArtifactStore.saveManifestToJournal(candidate.journal, round, writerContext.getPromptManifest());
            usage.setStages(usage.getStages() + 1);
            review = candidateReviewer.reviewCandidate(draft, outline, round, candidate, usage, budget).report();
            adoptedRound = round;
        }
        return new DraftOutcome(draft, !review.isApproved(), adoptedRound, false, review);
    }

    /** L6 PRECISE 首轮：双变体顺序生成（各自检查点去重）→ 双评择优（分数高者胜、平局取 A）→ 胜稿进重写回路。 */
    private DualOutcome runPreciseDualRound(CandidateSession candidate, WriterContext writerContext,
                                            ChapterOutline outline, StageUsage usage, ChapterBudget budget, long taskId) {
        String inputHash = CandidateCheckpointStore.writingInputHash(null, null);
        var resultA = writeVariantCandidate(candidate, writerContext, 1, inputHash, budget, taskId);
        var resultB = writeVariantCandidate(candidate, writerContext, 2, inputHash, budget, taskId);
        usage.addTokens(resultA.tokens() + resultB.tokens());
        boolean pickByScore = !(budget != null && budget.level().atLeast(BudgetLevel.L3));
        var reviewA = candidateReviewer.reviewCandidate(resultA.text(), outline, 1, candidate, usage, budget);
        boolean blockedA = candidate.blocked;
        CriticAgent.ReviewResult reviewB = null;
        boolean blockedB = false;
        boolean bWins = false;
        if (pickByScore) {
            reviewB = candidateReviewer.reviewCandidate(resultB.text(), outline, 1, candidate, usage, budget);
            blockedB = candidate.blocked;
            bWins = ReviewDecisions.scoreOf(reviewB.report()) > ReviewDecisions.scoreOf(reviewA.report());
        } else {
            budget.markDegraded();
        }
        var selected = bWins ? resultB : resultA;
        var loser = bWins ? resultA : resultB;
        int selectedVariant = bWins ? 2 : 1;
        candidate.blocked = bWins ? blockedB : blockedA;
        candidate.journal.write(StageCode.WRITING, 1, Map.of("text", selected.text(), "variant", selectedVariant),
                selected.tokens(), selected.text(), inputHash);
        if (pickByScore) {
            candidate.journal.write(StageCode.WRITING, preciseRejectedRound,
                    Map.of("text", loser.text(), "variant", bWins ? 1 : 2, "note", "precise-loser"),
                    loser.tokens(), loser.text(), inputHash + ":loser");
        }
        candidate.journal.write(StageCode.CRITIC, preciseWinnerRound, Map.of(
                "winner", bWins ? "B" : "A", "variant", selectedVariant, "adoptedRound", 1,
                "budgetExhausted", reviewB == null), 0, null, null);
        usage.setStages(usage.getStages() + 1);
        return new DualOutcome(selected.text(), (bWins ? reviewB : reviewA).report());
    }

    /** 写入Variant候选 */
    private WriterAgent.WriteResult writeVariantCandidate(CandidateSession candidate, WriterContext writerContext,
                                                          int variant, String inputHash, ChapterBudget budget, long taskId) {
        String variantHash = inputHash + ":variant" + variant;
        var saved = candidate.journal.recover(StageCode.WRITING, 1, variantHash);
        if (saved != null) {
            try {
                var artifact = JsonUtil.fromJson(saved.artifact(), Map.class);
                Object text = artifact == null ? null : artifact.get("text");
                if (text instanceof String value && CandidateCheckpointStore.textHash(value).equals(saved.checkedHash())
                        && !ChapterText.isEmpty(value)) {
                    return new WriterAgent.WriteResult(value, 0);
                }
            } catch (RuntimeException ignored) {
                // 检查点不可读：重新生成（宁可重做不可用错稿）
            }
        }
        BudgetGuard.guardForGeneration(budget, taskId, "PRECISE 双稿变体");
        var result = candidate.journal.model("WRITING:1:variant" + variant + ":" + inputHash,
                () -> writerAgent.writeVariant(writerContext, variant, chunk -> { }));
        String text = DraftTextSanitizer.clean(result.text());
        if (ChapterText.isEmpty(text)) {
            throw new CreationPipelineService.CandidateRejected("PRECISE 变体稿为空");
        }
        candidate.journal.write(StageCode.WRITING, 1, Map.of("text", text, "variant", variant),
                result.tokens(), text, variantHash);
        return new WriterAgent.WriteResult(text, result.tokens());
    }
}
