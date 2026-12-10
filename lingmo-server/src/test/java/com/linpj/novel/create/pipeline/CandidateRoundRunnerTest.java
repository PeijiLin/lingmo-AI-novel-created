package com.linpj.novel.create.pipeline;

import com.linpj.novel.create.agent.CriticAgent;
import com.linpj.novel.create.agent.WriterAgent;
import com.linpj.novel.create.bookcreation.BookCreationSnapshot;
import com.linpj.novel.create.config.PipelineBudgetProperties;
import com.linpj.novel.create.pojo.pipeline.ChapterOutline;
import com.linpj.novel.create.pojo.pipeline.CreationMode;
import com.linpj.novel.create.pojo.pipeline.Issue;
import com.linpj.novel.create.pojo.pipeline.PipelineRequest;
import com.linpj.novel.create.pojo.pipeline.ReviewReport;
import com.linpj.novel.create.pojo.pipeline.StageCode;
import com.linpj.novel.create.pojo.pipeline.StageUsage;
import com.linpj.novel.create.pojo.pipeline.WriterContext;
import com.linpj.novel.create.utils.JsonUtil;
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
        return new CandidateRoundRunner(candidateGate, candidateReviewer,
                new CandidateCheckpointStore(null), writerAgent, PRECISE_REJECTED_ROUND, PRECISE_WINNER_ROUND);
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
        var ref = new com.linpj.novel.create.pojo.pipeline.ModelRef(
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

    private static final class StubJournal implements CreationPipelineService.CandidateJournal {
        CreationPipelineService.CandidateCheckpoint recoverResult;
        final List<Object> writes = new java.util.ArrayList<>();

        @Override public void renew() { }
        @Override public void write(StageCode stage, int round, Object artifact, long tokens, String checkedText, String resumeInputHash) {
            writes.add(artifact);
        }
        @Override public CreationPipelineService.CandidateCheckpoint recover(StageCode stage, int round, String inputHash) {
            return recoverResult;
        }
        @Override public long recordedTokens() { return 0; }
    }
}
