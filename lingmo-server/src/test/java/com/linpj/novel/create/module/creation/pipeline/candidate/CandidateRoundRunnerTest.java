package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.common.config.properties.PipelineBudgetProperties;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.Issue;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.pipeline.budget.ChapterBudget;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.ProgressEmitter;

/**
 * 候选轮次主循环（Task 8 自 CreationPipelineService 拆出）：
 * STANDARD 单稿轮次、批准即停、PRECISE 双稿择优（检查点去重/分数胜出）、
 * 双稿失败降级单稿、预算 L1 关双稿、L2 紧缩只修 HIGH、写作检查点恢复优先。
 */
class CandidateRoundRunnerTest {

    private static final int PRECISE_REJECTED_ROUND = 98;
    private static final int PRECISE_WINNER_ROUND = 94;

    private final CandidateGate candidateGate = mock(CandidateGate.class);
    private final CandidateReviewer candidateReviewer = mock(CandidateReviewer.class);
    private final WriterAgent writerAgent = mock(WriterAgent.class);
    private final BookCreationSnapshot snapshot = mock(BookCreationSnapshot.class);
    private final ChapterOutline outline = new ChapterOutline();
    private final ProgressEmitter emitter = mock(ProgressEmitter.class);

    private CandidateRoundRunner runner() {
        return runner(false);
    }

    /** 带断点续写开关的 runner（默认关 = 存量用例行为） */
    private CandidateRoundRunner runner(boolean partialResume) {
        return new CandidateRoundRunner(candidateGate, candidateReviewer,
                new CandidateCheckpointStore(null), writerAgent, PRECISE_REJECTED_ROUND, PRECISE_WINNER_ROUND,
                partialResume);
    }

    /** 预置 WRITING:93 半截稿断点检查点 */
    private CreationPipelineService.CandidateCheckpoint partialCheckpoint(String text) {
        return new CreationPipelineService.CandidateCheckpoint(
                JsonUtil.toJson(Map.of("text", text, "partial", true)),
                CandidateCheckpointStore.textHash(text));
    }

    private CandidateSession sessionWith(StubJournal journal) {
        when(snapshot.writer(any())).thenReturn(mock(WriterContext.class));
        return new CandidateSession(snapshot, journal);
    }

    private PipelineRequest request() {
        PipelineRequest request = new PipelineRequest();
        request.setMaxRewriteRounds(2);
        return request;
    }

    private ReviewReport report(int score, boolean approved, String... severities) {
        ReviewReport report = new ReviewReport();
        report.setOverallScore(score);
        report.setApproved(approved);
        report.setIssues(java.util.Arrays.stream(severities).map(sev -> {
            Issue issue = new Issue();
            issue.setSeverity(sev);
            return issue;
        }).toList());
        return report;
    }

    private ChapterBudget budgetAt(StageUsage usage, long usedTokens) {
        PipelineBudgetProperties props = new PipelineBudgetProperties();
        props.getChapter().setMaxTokens(100);
        props.getChapter().setMaxElapsedMs(0);
        usage.addTokens(usedTokens);
        return new ChapterBudget(props.getChapter(), usage, System.currentTimeMillis());
    }

    @Test
    void standardSingleRoundAdoptsApprovedDraft() {
        StubJournal journal = new StubJournal();
        when(candidateGate.writeCandidate(any(), any(), any(), any(), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("正文一章", 10L));
        when(candidateReviewer.reviewCandidate(any(), any(), eq(1), any(), any(), any()))
                .thenReturn(new CriticAgent.ReviewResult(report(9, true), 5L));
        StageUsage usage = new StageUsage();

        var outcome = runner().runCandidateRounds(request(), 42L, emitter, usage, outline, null,
                sessionWith(journal), CreationMode.STANDARD);

        assertEquals("正文一章", outcome.draft());
        assertFalse(outcome.degraded());
        assertEquals(1, outcome.adoptedRound());
        verify(candidateGate, times(1)).writeCandidate(any(), any(), any(), any(), any(), eq(1), any());
    }

    @Test
    void candidateSessionRefStampsWriterContext() {
        StubJournal journal = new StubJournal();
        var ref = new com.linpj.novel.create.module.creation.pipeline.model.ModelRef(
                7L, CreationMode.STANDARD, 5L, 2, "user-model-x");
        var realContext = new WriterContext();
        when(snapshot.writer(any())).thenReturn(realContext);
        var session = new CandidateSession(snapshot, journal, ref);
        when(candidateGate.writeCandidate(any(), any(), any(), any(), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("正文一章", 10L));
        when(candidateReviewer.reviewCandidate(any(), any(), eq(1), any(), any(), any()))
                .thenReturn(new CriticAgent.ReviewResult(report(9, true), 5L));
        StageUsage usage = new StageUsage();

        runner().runCandidateRounds(request(), 42L, emitter, usage, outline, null,
                session, CreationMode.STANDARD);

        assertEquals(ref, realContext.getModelRef(), "候选会话的模型引用应盖到每轮组装的写作上下文");
    }

    @Test
    void restoredWritingSkipsGeneration() {
        StubJournal journal = new StubJournal();
        String restoredText = "恢复的正文";
        journal.recoverResult = new CreationPipelineService.CandidateCheckpoint(
                JsonUtil.toJson(Map.of("text", restoredText)),
                CandidateCheckpointStore.textHash(restoredText));
        when(candidateReviewer.reviewCandidate(any(), any(), eq(1), any(), any(), any()))
                .thenReturn(new CriticAgent.ReviewResult(report(8, true), 3L));

        var outcome = runner().runCandidateRounds(request(), 42L, emitter, new StageUsage(), outline, null,
                sessionWith(journal), CreationMode.STANDARD);

        assertEquals(restoredText, outcome.draft());
        verify(candidateGate, never()).writeCandidate(any(), any(), any(), any(), any(), anyInt(), any());
    }

    @Test
    void preciseDualPicksHigherScoredVariant() {
        StubJournal journal = new StubJournal();
        when(writerAgent.writeVariant(any(), eq(1), any())).thenReturn(new WriterAgent.WriteResult("A稿正文", 10L));
        when(writerAgent.writeVariant(any(), eq(2), any())).thenReturn(new WriterAgent.WriteResult("B稿正文", 20L));
        when(candidateReviewer.reviewCandidate(eq("A稿正文"), any(), anyInt(), any(), any(), any()))
                .thenReturn(new CriticAgent.ReviewResult(report(7, true), 5L));
        when(candidateReviewer.reviewCandidate(eq("B稿正文"), any(), anyInt(), any(), any(), any()))
                .thenReturn(new CriticAgent.ReviewResult(report(9, true), 5L));

        var outcome = runner().runCandidateRounds(request(), 42L, emitter, new StageUsage(), outline, null,
                sessionWith(journal), CreationMode.PRECISE);

        assertEquals("B稿正文", outcome.draft());
        assertEquals(1, outcome.adoptedRound());
        assertFalse(outcome.degraded());
    }

    @Test
    void preciseDualFailureDegradesToSingleDraft() {
        StubJournal journal = new StubJournal();
        when(writerAgent.writeVariant(any(), anyInt(), any()))
                .thenThrow(new RuntimeException("dual boom"));
        when(candidateGate.writeCandidate(any(), any(), any(), any(), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("单稿正文", 12L));
        when(candidateReviewer.reviewCandidate(any(), any(), eq(1), any(), any(), any()))
                .thenReturn(new CriticAgent.ReviewResult(report(8, true), 4L));

        var outcome = runner().runCandidateRounds(request(), 42L, emitter, new StageUsage(), outline, null,
                sessionWith(journal), CreationMode.PRECISE);

        assertEquals("单稿正文", outcome.draft());
        assertFalse(outcome.degraded());
    }

    @Test
    void budgetL1DisablesDualDraft() {
        StubJournal journal = new StubJournal();
        StageUsage usage = new StageUsage();
        ChapterBudget budget = budgetAt(usage, 85); // L1
        when(candidateGate.writeCandidate(any(), any(), any(), any(), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("单稿正文", 12L));
        when(candidateReviewer.reviewCandidate(any(), any(), eq(1), any(), any(), any()))
                .thenReturn(new CriticAgent.ReviewResult(report(8, true), 4L));

        var outcome = runner().runCandidateRounds(request(), 42L, emitter, usage, outline, budget,
                sessionWith(journal), CreationMode.PRECISE);

        assertEquals("单稿正文", outcome.draft());
        assertTrue(budget.degraded());
        verify(writerAgent, never()).writeVariant(any(), anyInt(), any());
    }

    @Test
    void budgetL2TightenStopsMediumOnlyRewrite() {
        StubJournal journal = new StubJournal();
        StageUsage usage = new StageUsage();
        ChapterBudget budget = budgetAt(usage, 95); // L2
        when(candidateGate.writeCandidate(any(), any(), any(), any(), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("首轮正文", 12L));
        // 首轮仅 MEDIUM 问题：L2 紧缩期不做打磨性重写（onlyHigh 通道关闭），直接收口
        when(candidateReviewer.reviewCandidate(any(), any(), eq(1), any(), any(), any()))
                .thenReturn(new CriticAgent.ReviewResult(report(6, false, "MEDIUM"), 4L));

        var outcome = runner().runCandidateRounds(request(), 42L, emitter, usage, outline, budget,
                sessionWith(journal), CreationMode.STANDARD);

        assertEquals("首轮正文", outcome.draft());
        assertEquals(1, outcome.adoptedRound());
        assertTrue(outcome.degraded());
        verify(candidateGate, times(1)).writeCandidate(any(), any(), any(), any(), any(), anyInt(), any());
    }

    @Test
    void roundOneRecoversPersistedPartialAndContinues() {
        StubJournal journal = new StubJournal();
        String partial = "正文。".repeat(90);
        journal.recoverByRound.put(CandidateCheckpointStore.PARTIAL_DRAFT_ROUND, partialCheckpoint(partial));
        when(candidateGate.resumeCandidateWriting(any(), any(), eq(partial), any(), any(), eq(1)))
                .thenReturn(new WriterAgent.WriteResult(partial + "续写段", 9L));
        when(candidateReviewer.reviewCandidate(any(), any(), eq(1), any(), any(), any()))
                .thenReturn(new CriticAgent.ReviewResult(report(8, true), 3L));

        var outcome = runner(true).runCandidateRounds(request(), 42L, emitter, new StageUsage(), outline, null,
                sessionWith(journal), CreationMode.STANDARD);

        assertEquals(partial + "续写段", outcome.draft());
        verify(candidateGate, times(1)).resumeCandidateWriting(any(), any(), eq(partial), any(), any(), eq(1));
        verify(candidateGate, never()).writeCandidate(any(), any(), any(), any(), any(), anyInt(), any());
    }

    @Test
    void roundBeyondOneNeverReadsPartialCheckpointAgain() {
        StubJournal journal = new StubJournal();
        String partial = "正文。".repeat(90);
        journal.recoverByRound.put(CandidateCheckpointStore.PARTIAL_DRAFT_ROUND, partialCheckpoint(partial));
        // 第 1 轮无整稿检查点、断点也不采用（不 stub resume 路径则 mock 返回 null 会 NPE，故 stub 为抛错探针）：
        // 本例断言点在 recover 调用记录——第 1 轮允许查一次 93（采用或未采用都只查第 1 轮），第 2 轮禁查。
        when(candidateGate.resumeCandidateWriting(any(), any(), any(), any(), any(), eq(1)))
                .thenReturn(new WriterAgent.WriteResult(partial + "续写段", 9L));
        when(candidateGate.writeCandidate(any(), any(), any(), any(), any(), eq(2), any()))
                .thenReturn(new WriterAgent.WriteResult("第二轮正文", 12L));
        when(candidateReviewer.reviewCandidate(any(), any(), eq(1), any(), any(), any()))
                .thenReturn(new CriticAgent.ReviewResult(report(6, false, "HIGH"), 3L));
        when(candidateReviewer.reviewCandidate(any(), any(), eq(2), any(), any(), any()))
                .thenReturn(new CriticAgent.ReviewResult(report(8, true), 3L));

        StageUsage usage = new StageUsage();
        var outcome = runner(true).runCandidateRounds(request(), 42L, emitter, usage, outline, budgetAt(usage, 0),
                sessionWith(journal), CreationMode.STANDARD);

        assertEquals("第二轮正文", outcome.draft());
        long partialReads = journal.recoverCalls.stream().filter(c -> c.equals("WRITING:93")).count();
        assertEquals(1, partialReads, "断点检查只允许在第 1 轮（第 2 轮起禁查）: " + journal.recoverCalls);
    }

    @Test
    void disabledFlagSkipsPartialRecovery() {
        StubJournal journal = new StubJournal();
        String partial = "正文。".repeat(90);
        journal.recoverByRound.put(CandidateCheckpointStore.PARTIAL_DRAFT_ROUND, partialCheckpoint(partial));
        when(candidateGate.writeCandidate(any(), any(), any(), any(), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("正常写作正文", 10L));
        when(candidateReviewer.reviewCandidate(any(), any(), eq(1), any(), any(), any()))
                .thenReturn(new CriticAgent.ReviewResult(report(9, true), 5L));

        var outcome = runner(false).runCandidateRounds(request(), 42L, emitter, new StageUsage(), outline, null,
                sessionWith(journal), CreationMode.STANDARD);

        assertEquals("正常写作正文", outcome.draft());
        assertFalse(journal.recoverCalls.contains("WRITING:93"), "开关关不得查断点: " + journal.recoverCalls);
        verify(candidateGate, never()).resumeCandidateWriting(any(), any(), any(), any(), any(), anyInt());
    }

    @Test
    void shortPartialCheckpointNotRecovered() {
        StubJournal journal = new StubJournal();
        journal.recoverByRound.put(CandidateCheckpointStore.PARTIAL_DRAFT_ROUND, partialCheckpoint("短断点。".repeat(10)));
        when(candidateGate.writeCandidate(any(), any(), any(), any(), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("正常写作正文", 10L));
        when(candidateReviewer.reviewCandidate(any(), any(), eq(1), any(), any(), any()))
                .thenReturn(new CriticAgent.ReviewResult(report(9, true), 5L));

        var outcome = runner(true).runCandidateRounds(request(), 42L, emitter, new StageUsage(), outline, null,
                sessionWith(journal), CreationMode.STANDARD);

        assertEquals("正常写作正文", outcome.draft());
        verify(candidateGate, never()).resumeCandidateWriting(any(), any(), any(), any(), any(), anyInt());
    }

    private static final class StubJournal implements CreationPipelineService.CandidateJournal {
        CreationPipelineService.CandidateCheckpoint recoverResult;
        final Map<Integer, CreationPipelineService.CandidateCheckpoint> recoverByRound = new java.util.HashMap<>();
        final List<String> recoverCalls = new java.util.ArrayList<>();
        final List<Object> writes = new java.util.ArrayList<>();

        @Override public void renew() { }
        @Override public void write(StageCode stage, int round, Object artifact, long tokens, String checkedText, String resumeInputHash) {
            writes.add(artifact);
        }
        @Override public CreationPipelineService.CandidateCheckpoint recover(StageCode stage, int round, String inputHash) {
            recoverCalls.add(stage.name() + ":" + round);
            var byRound = recoverByRound.get(round);
            return byRound != null ? byRound : recoverResult;
        }
        @Override public long recordedTokens() { return 0; }
    }
}
