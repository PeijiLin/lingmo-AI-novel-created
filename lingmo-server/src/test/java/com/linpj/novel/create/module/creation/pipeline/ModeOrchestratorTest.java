package com.linpj.novel.create.module.creation.pipeline;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.common.config.properties.PipelineBudgetProperties;
import com.linpj.novel.create.common.config.properties.PipelineFeatures;
import com.linpj.novel.create.module.creation.service.CostLedgerService;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult.SafetyDisposition;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.module.worldstate.service.ContextAssemblyService;
import org.junit.jupiter.api.Test;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.pipeline.budget.BudgetExhaustedException;
import com.linpj.novel.create.module.creation.pipeline.budget.BudgetGuard;
import com.linpj.novel.create.module.creation.pipeline.budget.ChapterBudget;
import com.linpj.novel.create.module.creation.pipeline.candidate.DraftOutcome;
import com.linpj.novel.create.module.creation.pipeline.candidate.FinalizeGate;
import com.linpj.novel.create.module.creation.pipeline.candidate.GatedDraft;
import com.linpj.novel.create.module.creation.pipeline.candidate.LedgerSettler;
import com.linpj.novel.create.module.creation.pipeline.stage.PlanOutcome;
import com.linpj.novel.create.module.creation.pipeline.stage.PlanningStage;
import com.linpj.novel.create.module.creation.pipeline.stage.PolishStage;
import com.linpj.novel.create.module.creation.pipeline.stage.RuleCheckStage;
import com.linpj.novel.create.module.creation.pipeline.stage.StageArtifactStore;
import com.linpj.novel.create.module.creation.pipeline.stage.WriterCriticLoop;
import com.linpj.novel.create.module.creation.pipeline.stage.WriterRetryExecutor;

/**
 * 模式编排（Task 8 自 CreationPipelineService 拆出）：
 * FAST 单写直达、STANDARD 回路后定稿、REFINED 降级标记合并冒泡、
 * PRECISE 预算 L1 关双稿降级 REFINED、双稿分数择优、双稿失败降级单稿。
 */
class ModeOrchestratorTest {

    private final WriterAgent writerAgent = mock(WriterAgent.class);
    private final WriterCriticLoop writerCriticLoop = mock(WriterCriticLoop.class);
    private final PlanningStage planningStage = mock(PlanningStage.class);
    private final PolishStage polishStage = mock(PolishStage.class);
    private final FinalizeGate finalizeGate = mock(FinalizeGate.class);
    private final LedgerSettler ledgerSettler = mock(LedgerSettler.class);
    private final StageArtifactStore artifactStore = mock(StageArtifactStore.class);
    private final WriterRetryExecutor writerRetryExecutor = mock(WriterRetryExecutor.class);
    private final RuleCheckStage ruleCheckStage = mock(RuleCheckStage.class);
    private final BudgetGuard budgetGuard = mock(BudgetGuard.class);
    private final PipelineFeatures pipelineFeatures = mock(PipelineFeatures.class);
    private final CostLedgerService costLedgerService = mock(CostLedgerService.class);
    private final CreationTaskService creationTaskService = mock(CreationTaskService.class);
    private final ContextAssemblyService contextAssemblyService = mock(ContextAssemblyService.class);
    private final ProgressEmitter emitter = mock(ProgressEmitter.class);
    private final ChapterOutline outline = new ChapterOutline();

    private ModeOrchestrator orchestrator() {
        return new ModeOrchestrator(writerAgent, writerCriticLoop, planningStage, polishStage, finalizeGate,
                ledgerSettler, artifactStore, writerRetryExecutor, ruleCheckStage, null, creationTaskService,
                contextAssemblyService, Schedulers.boundedElastic(), Duration.ofSeconds(180),
                "WRITING:1", 98, 94, 4, budgetGuard, pipelineFeatures, costLedgerService);
    }

    private PipelineRequest request() {
        PipelineRequest request = new PipelineRequest();
        request.setBookId(7L);
        request.setChapterId(11L);
        return request;
    }

    private ReviewReport report(int score, boolean approved) {
        ReviewReport report = new ReviewReport();
        report.setOverallScore(score);
        report.setApproved(approved);
        return report;
    }

    private void stubGatePassthrough() {
        when(finalizeGate.gateBeforeFinalize(any(), any(), any(), any()))
                .thenAnswer(inv -> new GatedDraft(inv.getArgument(3), false, SafetyDisposition.PASSED));
    }

    private PipelineOutcome outcomeOf(String text, boolean degraded) {
        return new PipelineOutcome(new PipelineFinalResult(text, "WRITING", 1, report(9, true), SafetyDisposition.PASSED),
                degraded);
    }

    @Test
    void fastWritesGateAndSettles() {
        stubGatePassthrough();
        when(contextAssemblyService.assembleWriterContext(any(), any())).thenReturn(mock(WriterContext.class));
        when(writerCriticLoop.writeFirstDraft(any(), any(), any(), any(), any()))
                .thenReturn(new WriterAgent.WriteResult("FAST正文", 50L));
        StageUsage usage = new StageUsage();

        var outcome = orchestrator().runFast(request(), 42L, emitter, usage, Map.of());

        assertEquals("FAST正文", outcome.result().text());
        assertFalse(outcome.degraded());
        assertEquals(50, usage.getTotalTokens());
        verify(ledgerSettler).settlePlotLedger(any(), eq("FAST正文"));
        verify(ledgerSettler).settleProposals(any(), eq(42L), eq("WRITING:1"));
    }

    @Test
    void runFastReceivesFeatures() {
        stubGatePassthrough();
        when(contextAssemblyService.assembleWriterContext(any(), any())).thenReturn(mock(WriterContext.class));
        when(writerCriticLoop.writeFirstDraft(any(), any(), any(), any(), any()))
                .thenReturn(new WriterAgent.WriteResult("FAST正文", 50L));

        orchestrator().runFast(request(), 42L, emitter, new StageUsage(), Map.of("partialResume", true));

        org.mockito.ArgumentCaptor<Map<String, Boolean>> captor = org.mockito.ArgumentCaptor.forClass(Map.class);
        verify(writerCriticLoop).writeFirstDraft(any(), any(), any(), any(), captor.capture());
        assertEquals(Boolean.TRUE, captor.getValue().get("partialResume"), "FAST 路径须收到合并后的 features");
    }

    @Test
    void standardLoopThenGate() {
        stubGatePassthrough();
        when(writerCriticLoop.runWriterCriticLoop(any(), any(), any(), any(), eq(null), eq(1), eq(2), any(), any()))
                .thenReturn(new DraftOutcome("STANDARD正文", false, 1, false, report(9, true)));

        var outcome = orchestrator().runStandard(request(), 42L, emitter, new StageUsage(), Map.of(), null);

        assertEquals("STANDARD正文", outcome.result().text());
        assertFalse(outcome.degraded());
    }

    @Test
    void refinedMergesPlanDegradation() {
        when(planningStage.runPlanning(any(), any(), any(), any(), eq(4), any()))
                .thenReturn(new PlanOutcome(outline, true));
        when(writerCriticLoop.runWriterCriticLoop(any(), any(), any(), any(), eq(outline), eq(2), eq(4), any(), any()))
                .thenReturn(new DraftOutcome("REFINED正文", false, 1, false, report(9, true)));
        when(polishStage.runPolishing(any(), any(), any(), any(), eq(outline), any(), any()))
                .thenReturn(outcomeOf("REFINED正文", false));

        var outcome = orchestrator().runRefined(request(), 42L, emitter, new StageUsage(), Map.of(), null);

        assertEquals("REFINED正文", outcome.result().text());
        assertTrue(outcome.degraded(), "Planner 降级标记必须冒泡");
    }

    private ChapterBudget budgetAt(StageUsage usage, long used) {
        PipelineBudgetProperties props = new PipelineBudgetProperties();
        props.getChapter().setMaxTokens(100);
        props.getChapter().setMaxElapsedMs(0);
        usage.addTokens(used);
        return new ChapterBudget(props.getChapter(), usage, System.currentTimeMillis());
    }

    @Test
    void preciseBudgetL1DegradesToRefinedSingleDraft() {
        when(planningStage.runPlanning(any(), any(), any(), any(), eq(4), any()))
                .thenReturn(new PlanOutcome(outline, false));
        when(writerCriticLoop.runWriterCriticLoop(any(), any(), any(), any(), eq(outline), eq(2), eq(4), any(), any()))
                .thenReturn(new DraftOutcome("单稿正文", false, 1, false, report(9, true)));
        when(polishStage.runPolishing(any(), any(), any(), any(), eq(outline), any(), any()))
                .thenReturn(outcomeOf("单稿正文", false));
        StageUsage usage = new StageUsage();
        ChapterBudget budget = budgetAt(usage, 85);

        var outcome = orchestrator().runPrecise(request(), 42L, emitter, usage, Map.of(), budget);

        assertEquals("单稿正文", outcome.result().text());
        assertTrue(outcome.degraded());
        verify(writerAgent, never()).writeVariant(any(), anyInt(), any());
    }

    @Test
    void preciseDualPicksHigherScoreVariant() {
        stubPreciseCommon();
        when(writerAgent.writeVariant(any(), eq(1), any())).thenReturn(new WriterAgent.WriteResult("A稿", 10L));
        when(writerAgent.writeVariant(any(), eq(2), any())).thenReturn(new WriterAgent.WriteResult("B稿", 20L));
        when(writerCriticLoop.reviewDraft(any(), any(), any(), eq("CRITIC:A"), eq("A稿"), any(), eq(false)))
                .thenReturn(new CriticAgent.ReviewResult(report(7, false), 5L));
        when(writerCriticLoop.reviewDraft(any(), any(), any(), eq("CRITIC:B"), eq("B稿"), any(), eq(false)))
                .thenReturn(new CriticAgent.ReviewResult(report(9, true), 5L));

        var outcome = orchestrator().runPrecise(request(), 42L, emitter, new StageUsage(), Map.of(), null);

        assertEquals("B稿", outcome.result().text());
        assertFalse(outcome.degraded());
    }

    @Test
    void preciseDualFailureDegradesToSingleDraft() {
        stubPreciseCommon();
        when(writerAgent.writeVariant(any(), anyInt(), any())).thenThrow(new RuntimeException("dual boom"));
        when(writerRetryExecutor.writeWithRetry(any(), any(), eq(null), eq(null), eq(null), eq(null), any()))
                .thenReturn(new WriterAgent.WriteResult("单稿正文", 15L));
        when(writerCriticLoop.reviewDraft(any(), any(), any(), eq("CRITIC:A"), eq("单稿正文"), any(), eq(false)))
                .thenReturn(new CriticAgent.ReviewResult(report(8, true), 5L));

        var outcome = orchestrator().runPrecise(request(), 42L, emitter, new StageUsage(), Map.of(), null);

        assertEquals("单稿正文", outcome.result().text());
        assertTrue(outcome.degraded());
    }

    @Test
    void executeFastCompletesTaskAndLedgersCost() {
        stubGatePassthrough();
        when(pipelineFeatures.merged(any())).thenReturn(Map.of());
        when(budgetGuard.openChapterBudget(any(), any(), anyLong())).thenReturn(mock(ChapterBudget.class));
        when(contextAssemblyService.assembleWriterContext(any(), any())).thenReturn(mock(WriterContext.class));
        when(writerCriticLoop.writeFirstDraft(any(), any(), any(), any(), any()))
                .thenReturn(new WriterAgent.WriteResult("FAST正文", 50L));
        PipelineRequest request = request();
        request.setMode(com.linpj.novel.create.module.creation.pipeline.model.CreationMode.FAST);

        boolean success = orchestrator().execute(request, 42L, emitter);

        assertTrue(success);
        verify(creationTaskService).completeTask(eq(42L), eq(false), eq(50), anyLong(), any());
        verify(costLedgerService).ledgerRun(eq(42L), eq("FAST"), eq(7L), eq(11L), any());
    }

    @Test
    void executeFailureFailsTaskAndStillLedgersCost() {
        stubGatePassthrough();
        when(pipelineFeatures.merged(any())).thenReturn(Map.of());
        when(budgetGuard.openChapterBudget(any(), any(), anyLong()))
                .thenThrow(new BudgetExhaustedException("预算耗尽"));
        PipelineRequest request = request();
        request.setMode(com.linpj.novel.create.module.creation.pipeline.model.CreationMode.FAST);

        boolean success = orchestrator().execute(request, 42L, emitter);

        assertFalse(success);
        verify(creationTaskService).failTask(eq(42L), eq("预算耗尽"));
        verify(costLedgerService).ledgerRun(eq(42L), eq("FAST"), eq(7L), eq(11L), any());
    }

    @Test
    void executeCostLedgerFailureIsSwallowed() {
        stubGatePassthrough();
        when(pipelineFeatures.merged(any())).thenReturn(Map.of());
        when(budgetGuard.openChapterBudget(any(), any(), anyLong())).thenReturn(mock(ChapterBudget.class));
        when(contextAssemblyService.assembleWriterContext(any(), any())).thenReturn(mock(WriterContext.class));
        when(writerCriticLoop.writeFirstDraft(any(), any(), any(), any(), any()))
                .thenReturn(new WriterAgent.WriteResult("FAST正文", 10L));
        org.mockito.Mockito.doThrow(new RuntimeException("ledger down")).when(costLedgerService)
                .ledgerRun(any(), any(), any(), any(), any());
        PipelineRequest request = request();
        request.setMode(com.linpj.novel.create.module.creation.pipeline.model.CreationMode.FAST);

        boolean success = orchestrator().execute(request, 42L, emitter);

        assertTrue(success);
    }

    private void stubPreciseCommon() {
        when(ruleCheckStage.reviewWithRules(any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(4));
        when(planningStage.runPlanning(any(), any(), any(), any(), eq(4), any()))
                .thenReturn(new PlanOutcome(outline, false));
        when(contextAssemblyService.assembleWriterContext(any(), any())).thenReturn(mock(WriterContext.class));
        // rewriteLoop 桩：以入参 draft/report 原样收口
        when(writerCriticLoop.rewriteLoop(any(), any(), any(), any(), any(), any(), any(), any(), anyInt(), anyInt(), any(), anyLong(), any()))
                .thenAnswer(inv -> new DraftOutcome(inv.getArgument(6), false, 1, false, inv.getArgument(7)));
        when(polishStage.runPolishing(any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    DraftOutcome draft = inv.getArgument(5);
                    return new PipelineOutcome(new PipelineFinalResult(draft.draft(), "WRITING", 1,
                            draft.review(), SafetyDisposition.PASSED), false);
                });
    }

    private static long anyLong() {
        return org.mockito.ArgumentMatchers.anyLong();
    }
}
