package com.linpj.novel.create.module.creation.pipeline.stage;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.agent.PolisherAgent;
import com.linpj.novel.create.common.config.properties.PipelineBudgetProperties;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult.SafetyDisposition;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.security.SensitiveTerms;
import com.linpj.novel.create.module.creation.security.StreamSafetyGate;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.module.worldstate.service.ContextAssemblyService;
import com.linpj.novel.create.module.worldstate.service.NodeCheckpointService;
import org.junit.jupiter.api.Test;

import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.pipeline.candidate.CandidateCheckpointStore;
import com.linpj.novel.create.module.creation.pipeline.budget.ChapterBudget;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.candidate.DraftOutcome;
import com.linpj.novel.create.module.creation.pipeline.candidate.FinalizeGate;
import com.linpj.novel.create.module.creation.pipeline.candidate.GatedDraft;
import com.linpj.novel.create.module.creation.pipeline.ProgressEmitter;

/**
 * 主链路润色阶段（Task 8 自 CreationPipelineService 拆出）：预算 L3 跳润色、
 * 润色+复核通过采用润色稿、复核不过/润色失败/流命中一律回退原稿（定稿门校验后补发）、
 * 复核通过才旁路落账（未采纳不入账）。
 */
class PolishStageTest {

    private static final String DRAFT_TEXT = "原稿正文";

    private final PolisherAgent polisherAgent = mock(PolisherAgent.class);
    private final CriticAgent criticAgent = mock(CriticAgent.class);
    private final ContextAssemblyService contextAssemblyService = mock(ContextAssemblyService.class);
    private final CreationTaskService creationTaskService = mock(CreationTaskService.class);
    private final NodeCheckpointService checkpointService = mock(NodeCheckpointService.class);
    private final StageArtifactStore artifactStore = mock(StageArtifactStore.class);
    private final FinalizeGate finalizeGate = mock(FinalizeGate.class);
    private final ProgressEmitter emitter = mock(ProgressEmitter.class);
    private final ChapterOutline outline = new ChapterOutline();

    private PolishStage stage(StreamSafetyGate gate) {
        return new PolishStage(polisherAgent, criticAgent, contextAssemblyService, creationTaskService,
                gate, artifactStore, new CandidateCheckpointStore(checkpointService), finalizeGate,
                99, "POLISHING:1");
    }

    private PipelineRequest request() {
        PipelineRequest request = new PipelineRequest();
        request.setBookId(7L);
        request.setChapterId(11L);
        request.setStyle("冷峻克制");
        return request;
    }

    private DraftOutcome original() {
        ReviewReport report = new ReviewReport();
        report.setApproved(true);
        report.setOverallScore(8);
        return new DraftOutcome(DRAFT_TEXT, false, 1, false, report);
    }

    private void stubGatePassthrough() {
        when(finalizeGate.gateBeforeFinalize(any(), any(), any(), any()))
                .thenAnswer(inv -> new GatedDraft(inv.getArgument(3), false, SafetyDisposition.PASSED));
    }

    private ChapterBudget budgetL3(StageUsage usage) {
        PipelineBudgetProperties props = new PipelineBudgetProperties();
        props.getChapter().setMaxTokens(100);
        props.getChapter().setMaxElapsedMs(0);
        usage.addTokens(100);
        return new ChapterBudget(props.getChapter(), usage, System.currentTimeMillis());
    }

    @Test
    void budgetL3SkipsPolishingAndAdoptsOriginal() {
        stubGatePassthrough();
        StageUsage usage = new StageUsage();
        ChapterBudget budget = budgetL3(usage);

        var outcome = stage(null).runPolishing(request(), 42L, emitter, usage, outline, original(), budget);

        verify(polisherAgent, never()).polish(any(), any(), any(), any());
        assertEquals(DRAFT_TEXT, outcome.result().text());
        assertTrue(outcome.degraded());
        assertTrue(budget.degraded());
    }

    @Test
    void polishAndVerifyApprovedAdoptsPolishedDraft() {
        stubContextsAndGate();
        when(polisherAgent.polish(eq(DRAFT_TEXT), eq("冷峻克制"), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色后正文", 10L));
        ReviewReport verifyReport = new ReviewReport();
        verifyReport.setApproved(true);
        when(criticAgent.verifyPolish(any(), eq(DRAFT_TEXT)))
                .thenReturn(new CriticAgent.ReviewResult(verifyReport, 5L));
        StageUsage usage = new StageUsage();

        var outcome = stage(null).runPolishing(request(), 42L, emitter, usage, outline, original(), null);

        assertEquals("润色后正文", outcome.result().text());
        assertEquals("POLISHING", outcome.result().stage());
        assertEquals(false, outcome.degraded());
        assertEquals(15, usage.getTotalTokens());
        verify(checkpointService).markSucceeded(eq(42L), eq("POLISHING:1"), any(), eq(15), eq(null));
    }

    @Test
    void verifyNotApprovedFallsBackToOriginal() {
        stubContextsAndGate();
        when(polisherAgent.polish(any(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色后正文", 10L));
        ReviewReport verifyReport = new ReviewReport();
        verifyReport.setApproved(false);
        when(criticAgent.verifyPolish(any(), any()))
                .thenReturn(new CriticAgent.ReviewResult(verifyReport, 5L));

        var outcome = stage(null).runPolishing(request(), 42L, emitter, new StageUsage(), outline, original(), null);

        assertEquals(DRAFT_TEXT, outcome.result().text());
        assertTrue(outcome.degraded());
        verify(checkpointService, never()).markSucceeded(any(), eq("POLISHING:1"), any(), anyInt(), any());
    }

    @Test
    void polisherFailureFallsBackToOriginal() {
        stubContextsAndGate();
        when(polisherAgent.polish(any(), any(), any(), any())).thenThrow(new RuntimeException("polisher down"));

        var outcome = stage(null).runPolishing(request(), 42L, emitter, new StageUsage(), outline, original(), null);

        assertEquals(DRAFT_TEXT, outcome.result().text());
        assertTrue(outcome.degraded());
    }

    @Test
    void streamHitDuringPolishFallsBackToOriginal() {
        stubContextsAndGate();
        StreamSafetyGate realGate = org.mockito.Mockito.spy(new StreamSafetyGate(new SensitiveTerms(), null));
        when(polisherAgent.polish(any(), any(), any(), any())).thenAnswer(inv -> {
            Consumer<String> sink = inv.getArgument(3);
            sink.accept("他被肢解了");
            return new PolisherAgent.PolishResult("不应到达", 1L);
        });

        var outcome = stage(realGate).runPolishing(request(), 42L, emitter, new StageUsage(), outline, original(), null);

        assertEquals(DRAFT_TEXT, outcome.result().text());
        assertTrue(outcome.degraded());
        // 必须走流命中专用分支（记 REWRITE 审计），而非被通用 catch(Exception) 吞掉——
        // 先前的假绿正源于 sink 取参下标错误时 NPE 被通用分支吞没
        verify(realGate).recordRewrite(any(), any(), any(), anyInt());
    }

    @Test
    void verifyFailureFallsBackToOriginal() {
        stubContextsAndGate();
        when(polisherAgent.polish(any(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色后正文", 10L));
        when(criticAgent.verifyPolish(any(), any())).thenThrow(new RuntimeException("verify down"));

        var outcome = stage(null).runPolishing(request(), 42L, emitter, new StageUsage(), outline, original(), null);

        assertEquals(DRAFT_TEXT, outcome.result().text());
        assertTrue(outcome.degraded());
    }

    @Test
    void resumedPolishingSkipsPolisherAndCritic() {
        stubGatePassthrough();
        ReviewReport verifyReport = new ReviewReport();
        verifyReport.setApproved(true);
        when(checkpointService.isResumable(eq(42L), eq("POLISHING:1"), any())).thenReturn(true);
        when(artifactStore.loadArtifactText(42L, StageCode.POLISHING, 1)).thenReturn("已落账润色稿");
        when(artifactStore.loadArtifactReport(42L, StageCode.CRITIC, 99)).thenReturn(verifyReport);
        StageUsage usage = new StageUsage();

        var outcome = stage(null).runPolishing(request(), 42L, emitter, usage, outline, original(), null);

        assertEquals("已落账润色稿", outcome.result().text());
        assertEquals("POLISHING", outcome.result().stage());
        assertEquals(0, usage.getTotalTokens(), "恢复稿零计费");
        verify(polisherAgent, never()).polish(any(), any(), any(), any());
        verify(criticAgent, never()).verifyPolish(any(), any());
    }

    private void stubContextsAndGate() {
        stubGatePassthrough();
        when(contextAssemblyService.assembleCriticContext(any(), any(), any())).thenReturn(mock(CriticContext.class));
    }
}
