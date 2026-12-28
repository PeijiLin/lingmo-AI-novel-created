package com.linpj.novel.create.module.creation.pipeline.stage;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.agent.PolisherAgent;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageEvent;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.security.FinalDraftGate;
import com.linpj.novel.create.module.creation.security.SensitiveTerms;
import com.linpj.novel.create.module.creation.security.StreamGuard;
import com.linpj.novel.create.module.creation.security.StreamSafetyGate;
import com.linpj.novel.create.module.creation.security.StreamSensitiveHitException;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.module.worldstate.service.ContextAssemblyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import com.linpj.novel.create.module.creation.pipeline.budget.BudgetLevel;
import com.linpj.novel.create.module.creation.pipeline.candidate.CandidateCheckpointStore;
import com.linpj.novel.create.module.creation.pipeline.budget.ChapterBudget;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.candidate.DraftOutcome;
import com.linpj.novel.create.module.creation.pipeline.candidate.FinalizeGate;
import com.linpj.novel.create.module.creation.pipeline.candidate.GatedDraft;
import com.linpj.novel.create.module.creation.pipeline.PipelineOutcome;
import com.linpj.novel.create.module.creation.pipeline.ProgressEmitter;
import com.linpj.novel.create.module.creation.pipeline.TaskCancellation;

/**
 * 主链路润色阶段（Task 8 自 CreationPipelineService 拆出）：情节不动硬约束 +
 * Critic 复核，复核不过回退原稿；润色内容以草稿态实时下发并过 STREAM 层，
 * 终稿在复核通过 + 定稿 gate 后以 REVISION 整体替换客户端缓冲。
 * 预算触顶（L3）跳过润色直接采用原稿。逻辑与拆分前逐字一致。
 */
public final class PolishStage {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(PolishStage.class);

    /** 润色器智能体 */
    private final PolisherAgent polisherAgent;
    /** 评审智能体 */
    private final CriticAgent criticAgent;
    /** 上下文装配服务 */
    private final ContextAssemblyService contextAssemblyService;
    /** 创建任务服务 */
    private final CreationTaskService creationTaskService;
    /** 流安全门禁 */
    private final StreamSafetyGate streamSafetyGate;
    /** 产物存储 */
    private final StageArtifactStore artifactStore;
    /** 检查点存储 */
    private final CandidateCheckpointStore checkpointStore;
    /** 定稿门禁 */
    private final FinalizeGate finalizeGate;
    /** 润色校验轮次 */
    private final int polishVerifyRound;
    /** polishing节点 */
    private final String polishingNode;

    public PolishStage(PolisherAgent polisherAgent, CriticAgent criticAgent,
                       ContextAssemblyService contextAssemblyService, CreationTaskService creationTaskService,
                       StreamSafetyGate streamSafetyGate, StageArtifactStore artifactStore,
                       CandidateCheckpointStore checkpointStore, FinalizeGate finalizeGate,
                       int polishVerifyRound, String polishingNode) {
        this.polisherAgent = polisherAgent;
        this.criticAgent = criticAgent;
        this.contextAssemblyService = contextAssemblyService;
        this.creationTaskService = creationTaskService;
        this.streamSafetyGate = streamSafetyGate;
        this.artifactStore = artifactStore;
        this.checkpointStore = checkpointStore;
        this.finalizeGate = finalizeGate;
        this.polishVerifyRound = polishVerifyRound;
        this.polishingNode = polishingNode;
    }

    /** 运行Polishing */
    public PipelineOutcome runPolishing(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                        StageUsage usage, ChapterOutline outline, DraftOutcome original, ChapterBudget budget) {
        TaskCancellation.check(creationTaskService, taskId); // 用户取消：阶段边界协作中止
        String draft = original.draft();
        // 预算触顶（L3/L4）：Polisher 让路（纯语言层增益，不产生新内容）——
        // 与"生成节点 L4 抛异常"的分层原则：L4 只拦"未产生新正文"的生成（Writer/评审/重写）；
        // 此处正文已完成，跳润色直接出章是最优止损形态（比任务失败对作者更有利）
        if (budget != null && budget.level().atLeast(BudgetLevel.L3)) {
            log.warn("预算触顶（L3）：跳过 Polisher，直接采用原稿: taskId={}", taskId);
            budget.markDegraded();
            GatedDraft gated = finalizeGate.gateBeforeFinalize(request, taskId, outline, draft);
            if (gated.repaired()) {
                emitter.emitStage(StageEvent.revision(StageCode.WRITING, original.adoptedRound()));
                emitter.emitContent(gated.text());
            }
            return gated.selected(StageCode.WRITING, original.adoptedRound(), original.review(), true);
        }
        // F2 第二批：润色断点恢复——同任务同原稿的 POLISHING:1 已通过（复核通过才落账）且产物仍在 →
        // 恢复润色稿与复核报告，不重跑 Polisher/Critic（恢复零计费）
        if (checkpointStore != null) {
            String polishInputHash = CandidateCheckpointStore.sha256Of("draft=" + draft);
            if (checkpointStore.isNodeResumable(taskId, polishingNode, polishInputHash)) {
                String savedText = artifactStore.loadArtifactText(taskId, StageCode.POLISHING, 1);
                ReviewReport savedReport = artifactStore.loadArtifactReport(taskId, StageCode.CRITIC, polishVerifyRound);
                if (savedText != null && savedReport != null && savedReport.isApproved()) {
                    log.info("断点续跑：恢复 POLISHING:1 润色稿与复核报告（不重跑，零重复计费）: taskId={}", taskId);
                    try {
                        GatedDraft gated = finalizeGate.gateBeforeFinalize(request, taskId, outline, savedText);
                        emitter.emitStage(StageEvent.revision(StageCode.POLISHING, 1));
                        emitter.emitContent(gated.text());
                        return gated.selected(StageCode.POLISHING, 1, savedReport, false);
                    } catch (Exception e) {
                        log.warn("润色恢复稿定稿门失败，回退原稿: {}", e.getMessage());
                        return fallbackToOriginalDraft(request, taskId, emitter, outline, original);
                    }
                }
            }
        }
        // F3 草稿态：STARTED 带 draft=true（前端据此进入"草稿缓冲"呈现，终稿以 REVISION 替换）
        emitter.emitStage(StageEvent.draft(StageCode.POLISHING, 4, 4));
        creationTaskService.advanceStage(taskId, StageCode.POLISHING.name());
        StringBuilder polishBuffer = new StringBuilder();
        // tee：既攒 buffer（复核/gate 用）又实时下发（草稿态）；外面包 STREAM guard（先拦后发）
        StreamGuard polishGuard = streamSafetyGate == null ? null : streamSafetyGate.newGuard();
        Consumer<String> tee = chunk -> {
            polishBuffer.append(chunk);
            emitter.emitContent(chunk);
        };
        Consumer<String> sink = polishGuard == null ? tee : polishGuard.guarded(tee);
        PolisherAgent.PolishResult polishResult;
        try {
            polishResult = polisherAgent.polish(draft, request.getStyle(), request.getModelRef(), sink);
            if (polishGuard != null) {
                polishGuard.flush(emitter::emitContent);
            }
        } catch (StreamSensitiveHitException hit) {
            // 润色流命中：命中词已拦下未下发；润色是增益件——回退原稿（比重生成便宜且原稿已过 Writer 侧 STREAM）
            // 审计记 REWRITE 桶（拦截率分子同口径：发生拦截且成功恢复，处置=截断回退）
            if (streamSafetyGate != null) {
                streamSafetyGate.recordRewrite(request.getBookId(), request.getChapterId(),
                        hit.hits(), hit.partialText().length());
            }
            log.warn("润色流式中置拦截，回退润色前原稿: taskId={}, hits={}",
                    taskId, FinalDraftGate.describe(hit.hits()));
            return fallbackToOriginalDraft(request, taskId, emitter, outline, original);
        } catch (Exception e) {
            log.warn("Polisher 失败，降级采用原稿: {}", e.getMessage());
            // 草稿可能已部分下发：无论发没发过都 REVISION 重置后补发原稿（幂等，客户端缓冲终态一致）
            return fallbackToOriginalDraft(request, taskId, emitter, outline, original);
        }
        try {
            artifactStore.saveArtifact(taskId, StageCode.POLISHING, 1, Map.of("text", polishResult.text()), polishResult.tokens());
            usage.addTokens(polishResult.tokens());
            usage.setStages(usage.getStages() + 1);

            CriticContext verifyContext =
                    contextAssemblyService.assembleCriticContext(request, polishResult.text(), outline);
            CriticAgent.ReviewResult verify = criticAgent.verifyPolish(verifyContext, draft);
            artifactStore.saveArtifact(taskId, StageCode.CRITIC, polishVerifyRound, verify.report(), verify.tokens());
            usage.addTokens(verify.tokens());
            usage.setStages(usage.getStages() + 1);
            // F2：润色节点旁路落账（输入指纹=润色前原稿；复核未过回退原稿时不上账——未采纳的事实不入账）
            if (verify.report().isApproved()) {
                checkpointStore.markNodeSucceeded(taskId, polishingNode,
                        CandidateCheckpointStore.sha256Of("draft=" + draft), polishResult.tokens() + verify.tokens(), null);
            }
            if (!verify.report().isApproved()) {
                log.warn("Polisher 复核未通过，回退润色前原稿: {}", verify.report().getSummary());
                return fallbackToOriginalDraft(request, taskId, emitter, outline, original);
            }
            // 定稿前安全 gate（M4-E3）：润色终稿定稿前过 gate，修复稿替换润色稿进入下方下发
            GatedDraft gated = finalizeGate.gateBeforeFinalize(request, taskId, outline, polishResult.text());
            // 复核通过：REVISION(POLISHING) 重置客户端缓冲（替换草稿态润色内容）后下发润色终稿——
            // 无论 gate 是否修复都整体替换（幂等，客户端终态 = 服务端采纳终稿）
            emitter.emitStage(StageEvent.revision(StageCode.POLISHING, 1));
            emitter.emitContent(gated.text());
            return gated.selected(StageCode.POLISHING, 1, verify.report(), false);
        } catch (Exception e) {
            // 无法确认润色稿通过复核时，用定稿门检查原稿并替换草稿缓冲。
            log.warn("润色复核环节失败，回退润色前原稿: {}", e.getMessage());
            return fallbackToOriginalDraft(request, taskId, emitter, outline, original);
        }
    }

    /** 润色回退：定稿 gate 校验原稿后，REVISION 重置客户端缓冲并补发（草稿态已污染缓冲时恢复一致） */
    private PipelineOutcome fallbackToOriginalDraft(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                                    ChapterOutline outline, DraftOutcome original) {
        GatedDraft gated = finalizeGate.gateBeforeFinalize(request, taskId, outline, original.draft());
        emitter.emitStage(StageEvent.revision(StageCode.POLISHING, 1));
        emitter.emitContent(gated.text());
        return gated.selected(StageCode.WRITING, original.adoptedRound(), original.review(), true);
    }
}
