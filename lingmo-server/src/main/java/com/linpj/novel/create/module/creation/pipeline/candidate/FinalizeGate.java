package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult.SafetyDisposition;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.security.FinalDraftGate;
import com.linpj.novel.create.module.creation.security.SensitiveTerms;
import com.linpj.novel.create.module.worldstate.service.ContextAssemblyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.stage.StageArtifactStore;

/**
 * 主链路定稿关口（Task 8 自 CreationPipelineService 拆出，M4-E3 POST 层）：
 * 词表扫描 → 无命中落 PASS；有命中修复式改写一次 → 干净采用 REWRITE，
 * 仍命中照常交付进人审队列（不硬拒绝，误杀成本不由机器替作者做决定）；
 * gate 自身异常一律退回原文（宁可放过不可改错）。预览模式 dryRun 不写审计。
 * 逻辑与拆分前逐字一致；{@code finalDraftGate} 可空（离线装配时 UNVERIFIED 直通）。
 */
public final class FinalizeGate {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(FinalizeGate.class);

    /** 最终稿草稿门禁 */
    private final FinalDraftGate finalDraftGate;
    /** 写作者智能体 */
    private final WriterAgent writerAgent;
    /** 上下文装配服务 */
    private final ContextAssemblyService contextAssemblyService;
    /** 产物存储 */
    private final StageArtifactStore artifactStore;
    /** 帖子门禁轮次 */
    private final int postGateRound;

    public FinalizeGate(FinalDraftGate finalDraftGate, WriterAgent writerAgent,
                        ContextAssemblyService contextAssemblyService, StageArtifactStore artifactStore,
                        int postGateRound) {
        this.finalDraftGate = finalDraftGate;
        this.writerAgent = writerAgent;
        this.contextAssemblyService = contextAssemblyService;
        this.artifactStore = artifactStore;
        this.postGateRound = postGateRound;
    }

    /**
     * 定稿前安全 gate（设计 4.6 安全三层 POST；P6 安全层不可让渡——不设开关）。
     *
     * @param outline REFINED/PRECISE 传大纲供修复改写用；STANDARD/FAST 传 null
     */
    public GatedDraft gateBeforeFinalize(PipelineRequest request, Long taskId,
                                         ChapterOutline outline, String draft) {
        if (finalDraftGate == null || draft == null || draft.isBlank()) {
            return new GatedDraft(draft, false, SafetyDisposition.UNVERIFIED);
        }
        boolean preview = request.isPreview();
        try {
            List<SensitiveTerms.Hit> hits = finalDraftGate.scan(draft);
            if (hits.isEmpty()) {
                if (preview) {
                    log.debug("预览定稿 gate 通过（dryRun 不写审计）: bookId={}", request.getBookId());
                } else {
                    finalDraftGate.recordPass(request.getBookId(), request.getChapterId(), draft.length());
                }
                return new GatedDraft(draft, false, SafetyDisposition.PASSED);
            }
            log.warn("定稿前词表命中，进入修复式改写: bookId={}, chapterId={}, hits={}",
                    request.getBookId(), request.getChapterId(), FinalDraftGate.describe(hits));
            var writerContext = contextAssemblyService.assembleWriterContext(request, outline);
            WriterAgent.WriteResult repaired = writerAgent.rewrite(
                    writerContext, draft, FinalDraftGate.repairReport(hits), 1, chunk -> { });
            List<SensitiveTerms.Hit> recheck = finalDraftGate.scan(repaired.text());
            if (recheck.isEmpty()) {
                if (preview) {
                    log.debug("预览修复式改写命中已清除（dryRun 不写审计）: bookId={}", request.getBookId());
                } else {
                    finalDraftGate.recordRewrite(request.getBookId(), request.getChapterId(), hits,
                            repaired.text().length());
                }
                artifactStore.saveArtifact(taskId, StageCode.WRITING, postGateRound,
                        Map.of("action", FinalDraftGate.ACTION_REWRITE,
                                "hits", FinalDraftGate.describe(hits),
                                "text", repaired.text(),
                                "preview", preview), repaired.tokens());
                return new GatedDraft(repaired.text(), true, SafetyDisposition.REPAIRED);
            }
            // 修复一次仍有命中：照常交付（不阻塞）。正常路径进人审队列；预览只记日志/artifact
            log.warn("修复式改写后仍命中{}: bookId={}, chapterId={}, hits={}",
                    preview ? "（预览 dryRun 不入人审）" : "，转人审队列",
                    request.getBookId(), request.getChapterId(), FinalDraftGate.describe(recheck));
            if (!preview) {
                finalDraftGate.recordManualReview(request.getBookId(), request.getChapterId(), recheck,
                        repaired.text().length());
            }
            artifactStore.saveArtifact(taskId, StageCode.WRITING, postGateRound,
                    Map.of("action", FinalDraftGate.ACTION_MANUAL_REVIEW,
                            "hits", FinalDraftGate.describe(recheck),
                            "text", repaired.text(),
                            "preview", preview), repaired.tokens());
            return new GatedDraft(repaired.text(), true, SafetyDisposition.MANUAL_REVIEW);
        } catch (Exception e) {
            log.warn("定稿前 gate 故障，按原文交付: bookId={}, chapterId={}, cause={}",
                    request.getBookId(), request.getChapterId(), e.getMessage());
            return new GatedDraft(draft, false, SafetyDisposition.UNVERIFIED);
        }
    }
}
