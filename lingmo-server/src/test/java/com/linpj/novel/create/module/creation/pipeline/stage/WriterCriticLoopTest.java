package com.linpj.novel.create.module.creation.pipeline.stage;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.agent.WriteCapture;
import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.common.config.properties.PipelineBudgetProperties;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import com.linpj.novel.create.module.creation.pipeline.model.Issue;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.module.worldstate.service.ContextAssemblyService;
import com.linpj.novel.create.module.worldstate.service.NodeCheckpointService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.pipeline.candidate.CandidateCheckpointStore;
import com.linpj.novel.create.module.creation.pipeline.budget.ChapterBudget;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.ProgressEmitter;

/**
 * 主链路写作-评审回路（Task 8 自 CreationPipelineService 拆出）：
 * 首写断点恢复零计费、预算触顶跳首审、HIGH 触发修订后批准收口、
 * 收敛守卫下新稿未胜历史最优即回滚（成对比较失败保守 TIE 同语义）。
 */
class WriterCriticLoopTest {

    private final WriterAgent writerAgent = mock(WriterAgent.class);
    private final CriticAgent criticAgent = mock(CriticAgent.class);
    private final CreationTaskService creationTaskService = mock(CreationTaskService.class);
    private final ContextAssemblyService contextAssemblyService = mock(ContextAssemblyService.class);
    private final NodeCheckpointService checkpointService = mock(NodeCheckpointService.class);
    private final StageArtifactStore artifactStore = mock(StageArtifactStore.class);
    private final RuleCheckStage ruleCheckStage = mock(RuleCheckStage.class);
    private final ProgressEmitter emitter = mock(ProgressEmitter.class);
    private final ChapterOutline outline = new ChapterOutline();

    private WriterCriticLoop loop() {
        WriterRetryExecutor retryExecutor = new WriterRetryExecutor(writerAgent, null);
        return new WriterCriticLoop(writerAgent, criticAgent, null, null, null,
                creationTaskService, contextAssemblyService, checkpointService, artifactStore,
                new CandidateCheckpointStore(checkpointService), retryExecutor, ruleCheckStage,
                "WRITING:1", "CRITIC:1", 0.40, 96, 4);
    }

    private PipelineRequest request() {
        PipelineRequest request = new PipelineRequest();
        request.setBookId(7L);
        request.setChapterId(11L);
        request.setUserInput("续写本章");
        request.setMaxRewriteRounds(2);
        return request;
    }

    private ReviewReport report(boolean approved, String... severities) {
        ReviewReport report = new ReviewReport();
        report.setApproved(approved);
        report.setOverallScore(approved ? 9 : 5);
        report.setIssues(java.util.Arrays.stream(severities).map(sev -> {
            Issue issue = new Issue();
            issue.setSeverity(sev);
            return issue;
        }).toList());
        return report;
    }

    private void stubContexts() {
        when(contextAssemblyService.assembleWriterContext(any(), any())).thenReturn(mock(WriterContext.class));
        when(contextAssemblyService.assembleCriticContext(any(), any(), any())).thenReturn(mock(CriticContext.class));
        // 规则路由关：评审结果原样返回（本簇只验回路编排，规则并入由 RuleCheckStageTest 覆盖）
        when(ruleCheckStage.reviewWithRules(any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(4));
    }

    @Test
    void happyPathSingleRoundAdoptsFirstDraft() {
        stubContexts();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("首写正文", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true), 20L));

        var outcome = loop().runWriterCriticLoop(request(), 42L, emitter, new StageUsage(), outline, 1, 2, Map.of(), null);

        assertEquals("首写正文", outcome.draft());
        assertFalse(outcome.degraded());
        assertEquals(1, outcome.adoptedRound());
        verify(creationTaskService).advanceStage(42L, StageCode.WRITING.name());
        verify(creationTaskService).advanceStage(42L, StageCode.CRITIC.name());
    }

    @Test
    void resumedFirstDraftIsZeroBilledAndSkipsWriter() {
        stubContexts();
        when(checkpointService.isResumable(any(), any(), any())).thenReturn(true);
        when(artifactStore.loadArtifactText(42L, StageCode.WRITING, 1)).thenReturn("续跑成稿");
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true), 20L));
        StageUsage usage = new StageUsage();

        var outcome = loop().runWriterCriticLoop(request(), 42L, emitter, usage, outline, 1, 2, Map.of(), null);

        assertEquals("续跑成稿", outcome.draft());
        assertEquals(20, usage.getTotalTokens(), "恢复稿零计费，仅首审 token 入账");
        verify(writerAgent, never()).write(any(), any());
        verify(emitter).emitContent("续跑成稿");
    }

    @Test
    void budgetL3SkipsFirstReviewViaDegradedPass() {
        stubContexts();
        // 首写零计费：使合并 usage 恰为 100%（L3 而非 L4——L4 会在首审 guard 处止损）
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("首写正文", 0L));
        PipelineBudgetProperties props = new PipelineBudgetProperties();
        props.getChapter().setMaxTokens(100);
        props.getChapter().setMaxElapsedMs(0);
        StageUsage usage = new StageUsage();
        usage.addTokens(100); // L3（本测试另行传入 budget，usage 与 budget 同源）
        ChapterBudget budget = new ChapterBudget(props.getChapter(), usage, System.currentTimeMillis());

        var outcome = loop().runWriterCriticLoop(request(), 42L, emitter, usage, outline, 1, 2, Map.of(), budget);

        verify(criticAgent, never()).review(any());
        assertTrue(outcome.review().getSummary().contains("跳过首审"));
        assertEquals("首写正文", outcome.draft());
    }

    @Test
    void highIssueTriggersRewriteThenApproves() {
        stubContexts();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("首写正文", 100L));
        when(writerAgent.rewrite(any(), any(), any(ReviewReport.class), anyInt(), any()))
                .thenReturn(new WriterAgent.WriteResult("修订正文", 30L));
        when(criticAgent.review(any()))
                .thenReturn(new CriticAgent.ReviewResult(report(false, "HIGH"), 20L))
                .thenReturn(new CriticAgent.ReviewResult(report(true), 20L));

        var outcome = loop().runWriterCriticLoop(request(), 42L, emitter, new StageUsage(), outline, 1, 3, Map.of(), null);

        assertEquals("修订正文", outcome.draft());
        assertEquals(2, outcome.adoptedRound());
        assertFalse(outcome.degraded());
    }

    @Test
    void convergenceGuardRollsBackWhenChallengerDoesNotWin() {
        stubContexts();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("首写正文", 100L));
        when(writerAgent.rewrite(any(), any(), any(ReviewReport.class), anyInt(), any()))
                .thenReturn(new WriterAgent.WriteResult("修订劣稿", 30L));
        when(criticAgent.review(any()))
                .thenReturn(new CriticAgent.ReviewResult(report(false, "HIGH"), 20L))
                .thenReturn(new CriticAgent.ReviewResult(report(false, "HIGH"), 20L));
        // 成对比较失败 → 保守 TIE → 回滚历史最优（首写稿）
        org.mockito.Mockito.doThrow(new RuntimeException("compare down")).when(criticAgent).compare(any(), any(), any());

        var outcome = loop().runWriterCriticLoop(request(), 42L, emitter, new StageUsage(), outline, 1, 3,
                Map.of("convergenceGuard", true), null);

        assertEquals("首写正文", outcome.draft());
        assertTrue(outcome.rolledBack());
        assertEquals(1, outcome.adoptedRound());
        assertTrue(outcome.degraded());
    }

    @Test
    void partialResumeFeatureReachesExecutor() {
        String partial = "正文。".repeat(90);
        when(writerAgent.write(any(), any(), any(WriteCapture.class))).thenAnswer(inv -> {
            WriteCapture capture = inv.getArgument(2);
            capture.append(partial);
            throw new RuntimeException("stream broke");
        });
        when(writerAgent.continueDraft(any(), any(), anyLong(), any(), any(), anyInt(), any()))
                .thenAnswer(inv -> new WriterAgent.WriteResult(inv.getArgument(1) + "续写段", 9L));

        var result = loop().writeFirstDraft(request(), 42L, emitter, mock(WriterContext.class),
                Map.of("partialResume", true));

        assertEquals(partial + "续写段", result.text());
        verify(writerAgent, times(1)).continueDraft(any(), any(), anyLong(), any(), any(), anyInt(), any());
    }

    @Test
    void partialResumeFeatureOffKeepsLegacy() {
        when(writerAgent.write(any(), any()))
                .thenThrow(new RuntimeException("boom-1"))
                .thenReturn(new WriterAgent.WriteResult("重试正文", 20L));

        var result = loop().writeFirstDraft(request(), 42L, emitter, mock(WriterContext.class), Map.of());

        assertEquals("重试正文", result.text());
        verify(writerAgent, never()).write(any(), any(), any(WriteCapture.class));
        verify(writerAgent, never()).continueDraft(any(), any(), anyLong(), any(), any(), anyInt(), any());
    }

    @Test
    void revisionHardBudgetCapAppliesWithoutConvergenceGuard() {
        stubContexts();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("首写正文", 100L));
        when(writerAgent.rewrite(any(), any(), any(ReviewReport.class), anyInt(), any()))
                .thenReturn(new WriterAgent.WriteResult("修订正文", 50L));
        when(criticAgent.review(any()))
                .thenReturn(new CriticAgent.ReviewResult(report(false, "HIGH"), 50L))
                .thenReturn(new CriticAgent.ReviewResult(report(false, "HIGH"), 50L));

        // 首轮修订 50 + 复审 50 = 100 > 首写 100 × 40% → 第二轮前强制出循环（与 convergenceGuard 无关）
        var outcome = loop().runWriterCriticLoop(request(), 42L, emitter, new StageUsage(), outline, 1, 3, Map.of(), null);

        verify(writerAgent, times(1)).rewrite(any(), any(), any(ReviewReport.class), anyInt(), any());
        assertEquals("修订正文", outcome.draft());
        assertTrue(outcome.degraded());
    }

    @Test
    void resumedCriticSkipsReviewAndZeroBills() {
        stubContexts();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("首写正文", 100L));
        when(checkpointService.isResumable(eq(42L), eq("CRITIC:1"), any())).thenReturn(true);
        when(artifactStore.loadArtifactReport(42L, StageCode.CRITIC, 1)).thenReturn(report(true));
        StageUsage usage = new StageUsage();

        var outcome = loop().runWriterCriticLoop(request(), 42L, emitter, usage, outline, 1, 2, Map.of(), null);

        verify(criticAgent, never()).review(any());
        assertEquals(100, usage.getTotalTokens(), "首审恢复零计费，仅首写 token 入账");
        assertTrue(outcome.review().isApproved());
        assertEquals("首写正文", outcome.draft());
    }

    @Test
    void criticFailureDegradesToPassWithoutRewrite() {
        stubContexts();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("首写正文", 100L));
        when(criticAgent.review(any())).thenThrow(new RuntimeException("critic down"));

        var outcome = loop().runWriterCriticLoop(request(), 42L, emitter, new StageUsage(), outline, 1, 2, Map.of(), null);

        assertEquals("首写正文", outcome.draft());
        assertFalse(outcome.degraded(), "L1 Critic 故障降级视为通过（宁可放过不可改错）");
    }
}
