package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.module.creation.pipeline.model.AgentEvent;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult.SafetyDisposition;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.creation.security.FinalDraftGate;
import com.linpj.novel.create.module.creation.security.SensitiveTerms;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.DraftTextSanitizer;

import java.util.List;
import java.util.Map;
import com.linpj.novel.create.module.creation.pipeline.budget.BudgetGuard;
import com.linpj.novel.create.module.creation.pipeline.budget.ChapterBudget;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.ProgressEmitter;
import com.linpj.novel.create.module.creation.pipeline.stage.WikiCitationCheck;
import com.linpj.novel.create.module.creation.pipeline.stage.WriterRetryExecutor;

/**
 * 候选安全关口簇（Task 8 自 CreationPipelineService 拆出）：候选终稿的 POST 层
 * 安全门——词表扫描无命中直通落 PASS；命中优先恢复检查点修复稿，否则经安全
 * 修复改写一次并复查；修复后仍命中转人工拒绝。候选写作（writeCandidate）的
 * 空稿拒绝与清洗同样收敛于此。逻辑与拆分前逐字一致。
 */
public final class CandidateGate {

    /** 空稿检查点轮次标记（与 PRECISE 落选稿轮次同值不同义，沿用既有编号） */
    static final int EMPTY_CANDIDATE_ROUND = 94;

    /** 最终稿草稿门禁 */
    private final FinalDraftGate finalDraftGate;
    /** 检查点存储 */
    private final CandidateCheckpointStore checkpointStore;
    /** 写作者重试执行器 */
    private final WriterRetryExecutor writerRetryExecutor;
    /** 帖子门禁轮次 */
    private final int postGateRound;
    /** 写作者智能体 */
    private final WriterAgent writerAgent;
    /** 是否partial恢复执行 */
    private final boolean partialResume;

    /** 构造安全关口簇（writerAgent 供跨代断点续写直调 continueDraft；partialResume 为部署开关值） */
    public CandidateGate(FinalDraftGate finalDraftGate, CandidateCheckpointStore checkpointStore,
                         WriterRetryExecutor writerRetryExecutor, int postGateRound,
                         WriterAgent writerAgent, boolean partialResume) {
        this.finalDraftGate = finalDraftGate;
        this.checkpointStore = checkpointStore;
        this.writerRetryExecutor = writerRetryExecutor;
        this.postGateRound = postGateRound;
        this.writerAgent = writerAgent;
        this.partialResume = partialResume;
    }

    /** 写入候选 */
    public WriterAgent.WriteResult writeCandidate(WriterContext context, ProgressEmitter emitter,
                                                  ReviewReport review, String draft, CandidateSession candidate,
                                                  int round, String inputHash) {
        // 断点落盘只认第 1 轮（跨代恢复也只查第 1 轮）；重写轮同代续写不落盘
        var resume = new WriterRetryExecutor.ResumeOptions(partialResume, round == 1 ? inputHash : null);
        var written = writerRetryExecutor.writeWithRetry(context, emitter, review, draft, candidate.journal,
                "WRITING:" + round + ":" + inputHash, resume);
        String text = DraftTextSanitizer.clean(written.text());
        if (ChapterText.isEmpty(text)) {
            candidate.journal.write(StageCode.WRITING, EMPTY_CANDIDATE_ROUND, Map.of("reason", "EMPTY_DRAFT"),
                    written.tokens(), null, null);
            throw new CreationPipelineService.CandidateRejected("未生成有效候选正文");
        }
        emitCitationCheck(context, emitter, candidate, round, text);
        return new WriterAgent.WriteResult(text, written.tokens());
    }

    /**
     * 跨代断点续写：从已落盘半截稿续写一次（经 journal.model 计费），
     * 清洗后以 resume=partial 标记落账本轮检查点；空稿拒绝与正常写作同口径。
     */
    public WriterAgent.WriteResult resumeCandidateWriting(WriterContext context, ProgressEmitter emitter,
                                                          String partial, String inputHash,
                                                          CandidateSession candidate, int round) {
        String node = "WRITING:" + round + ":" + inputHash;
        var written = candidate.journal.model(node + ":CONT",
                () -> writerAgent.continueDraft(context, partial, 0, null, null, round, emitter::emitContent));
        String text = DraftTextSanitizer.clean(written.text());
        if (ChapterText.isEmpty(text)) {
            candidate.journal.write(StageCode.WRITING, EMPTY_CANDIDATE_ROUND, Map.of("reason", "EMPTY_RESUMED_DRAFT"),
                    written.tokens(), null, null);
            throw new CreationPipelineService.CandidateRejected("断点续写未生成有效候选正文");
        }
        candidate.journal.write(StageCode.WRITING, round, Map.of("text", text, "resume", "partial"),
                written.tokens(), text, inputHash);
        emitCitationCheck(context, emitter, candidate, round, text);
        return new WriterAgent.WriteResult(text, written.tokens());
    }

    /** 门禁候选 */
    public GatedDraft gateCandidate(String draft, ChapterOutline outline, CandidateSession candidate,
                                    ProgressEmitter emitter, StageUsage usage, ChapterBudget budget, long taskId) {
        candidate.journal.renew();
        var hits = scanCandidate(draft);
        long bookId = candidate.snapshot.bookId();
        if (hits.isEmpty()) {
            finalDraftGate.recordPass(bookId, null, draft.length());
            return new GatedDraft(draft, false, SafetyDisposition.PASSED);
        }
        ReviewReport repair = FinalDraftGate.repairReport(hits);
        String inputHash = CandidateCheckpointStore.writingInputHash(draft, repair);
        String restored = checkpointStore.recoverWriting(candidate.journal, postGateRound, inputHash);
        WriterAgent.WriteResult repaired;
        if (restored == null) {
            BudgetGuard.guardForGeneration(budget, taskId, "候选安全修复");
            finalDraftGate.recordRewrite(bookId, null, hits, draft.length());
            var repairContext = candidate.snapshot.writer(outline);
            repairContext.setModelRef(candidate.modelRef);
            repaired = writeCandidate(repairContext, emitter, repair, draft, candidate,
                    postGateRound, inputHash);
        } else {
            repaired = new WriterAgent.WriteResult(restored, 0);
        }
        usage.addTokens(repaired.tokens());
        usage.setStages(usage.getStages() + 1);
        var remaining = scanCandidate(repaired.text());
        boolean passed = remaining.isEmpty();
        if (restored == null) {
            candidate.journal.write(StageCode.WRITING, postGateRound, Map.of("text", repaired.text(),
                    "action", passed ? FinalDraftGate.ACTION_REWRITE : FinalDraftGate.ACTION_MANUAL_REVIEW,
                    "hits", FinalDraftGate.describe(passed ? hits : remaining)), repaired.tokens(), repaired.text(), inputHash);
        }
        if (!passed) {
            finalDraftGate.recordManualReview(bookId, null, remaining, repaired.text().length());
            throw new CreationPipelineService.CandidateRejected("候选终稿需要安全人审");
        }
        return new GatedDraft(repaired.text(), true, SafetyDisposition.REPAIRED);
    }

    /**
     * P4 引文校验发射：正文引用了注入上下文之外的 wiki id 时 ok=false（标记保留在正文里，
     * 不静默删除）；无引用不发射。发射失败不影响候选主流程。
     */
    private void emitCitationCheck(WriterContext context, ProgressEmitter emitter,
                                   CandidateSession candidate, int round, String text) {
        var result = WikiCitationCheck.check(text,
                context == null ? null : context.getWorldSetting(),
                context == null ? null : context.getCharacterInfo(),
                context == null ? null : context.getStoryDigest(),
                context == null ? null : context.getActivePlotThreads(),
                context == null ? null : context.getUserInput());
        if (result.cited().isEmpty() || emitter == null) {
            return;
        }
        try {
            emitter.emitAgent(AgentEvent.citationCheck(
                    candidate.snapshot == null ? null : candidate.snapshot.runId(),
                    "WRITING:" + round, round, null, result.ok(), WikiCitationCheck.payload(result)));
        } catch (RuntimeException ignored) {
            // 可见性事件失败不阻断候选落盘
        }
    }

    /** scan候选 */
    public List<SensitiveTerms.Hit> scanCandidate(String text) {
        try {
            return finalDraftGate.scan(text);
        } catch (RuntimeException e) {
            throw new CreationPipelineService.CandidateRejected("候选安全校验无法完成", e);
        }
    }
}
