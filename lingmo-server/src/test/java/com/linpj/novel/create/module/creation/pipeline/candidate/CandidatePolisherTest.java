package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.agent.PolisherAgent;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.common.config.properties.PipelineBudgetProperties;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.pipeline.budget.ChapterBudget;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/**
 * 候选润色簇（Task 8 自 CreationPipelineService 拆出）：非 REFINED/PRECISE 模式跳过、
 * 预算 L3 跳过并标记降级、润色检查点恢复优先、润色/复核失败回退原稿、
 * 账本层异常透传、复核不通过回退原稿但已耗 token 照常入账。
 */
class CandidatePolisherTest {

    private static final int POLISH_VERIFY_ROUND = 99;
    private static final String DRAFT_TEXT = "原稿正文";

    private final PolisherAgent polisherAgent = mock(PolisherAgent.class);
    private final CriticAgent criticAgent = mock(CriticAgent.class);
    private final BookCreationSnapshot snapshot = mock(BookCreationSnapshot.class);
    private final ChapterOutline outline = new ChapterOutline();

    private CandidatePolisher polisher() {
        return new CandidatePolisher(polisherAgent, criticAgent, POLISH_VERIFY_ROUND);
    }

    private CandidateSession sessionWith(StubJournal journal) {
        when(snapshot.critic(any(), any())).thenReturn(mock(CriticContext.class));
        return new CandidateSession(snapshot, journal);
    }

    private DraftOutcome draftOutcome() {
        return new DraftOutcome(DRAFT_TEXT, false, 1, false, new ReviewReport());
    }

    private ReviewReport report(boolean approved) {
        ReviewReport report = new ReviewReport();
        report.setApproved(approved);
        report.setOverallScore(approved ? 9 : 5);
        return report;
    }

    @Test
    void nonRefinedModesSkipPolishing() {
        var result = polisher().polishCandidate(CreationMode.STANDARD, draftOutcome(), outline,
                sessionWith(new StubJournal()), new StageUsage(), null);

        assertEquals(DRAFT_TEXT, result.text());
        assertNull(result.review());
        assertFalse(result.polished());
        verify(polisherAgent, never()).polish(any(), any(), any(), any());
    }

    @Test
    void budgetL3SkipsAndMarksDegraded() {
        PipelineBudgetProperties props = new PipelineBudgetProperties();
        props.getChapter().setMaxTokens(100);
        props.getChapter().setMaxElapsedMs(0);
        StageUsage usage = new StageUsage();
        usage.addTokens(100);
        ChapterBudget budget = new ChapterBudget(props.getChapter(), usage, System.currentTimeMillis());

        var result = polisher().polishCandidate(CreationMode.REFINED, draftOutcome(), outline,
                sessionWith(new StubJournal()), usage, budget);

        assertFalse(result.polished());
        assertTrue(budget.degraded());
        verify(polisherAgent, never()).polish(any(), any(), any(), any());
    }

    @Test
    void freshPolishAndVerifyApprovedAdoptsPolished() {
        StubJournal journal = new StubJournal();
        when(polisherAgent.polish(eq(DRAFT_TEXT), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色<!--标记-->后正文", 10L));
        when(criticAgent.verifyPolish(any(), eq(DRAFT_TEXT)))
                .thenReturn(new CriticAgent.ReviewResult(report(true), 5L));
        StageUsage usage = new StageUsage();

        var result = polisher().polishCandidate(CreationMode.REFINED, draftOutcome(), outline,
                sessionWith(journal), usage, null);

        assertTrue(result.polished());
        assertEquals("润色后正文", result.text());
        assertEquals(15, usage.getTotalTokens());
        assertEquals(2, usage.getStages());
        assertTrue(journal.writes.stream().anyMatch(w -> w.stage() == StageCode.POLISHING && w.round() == 1));
        assertTrue(journal.writes.stream().anyMatch(w -> w.stage() == StageCode.CRITIC && w.round() == POLISH_VERIFY_ROUND));
    }

    @Test
    void restoredPolishSkipsPolisherCall() {
        StubJournal journal = new StubJournal();
        String polishedText = "恢复的润色稿";
        journal.recoverResult = new CreationPipelineService.CandidateCheckpoint(
                JsonUtil.toJson(Map.of("text", polishedText)),
                CandidateCheckpointStore.textHash(polishedText));
        when(criticAgent.verifyPolish(any(), eq(DRAFT_TEXT)))
                .thenReturn(new CriticAgent.ReviewResult(report(true), 4L));

        var result = polisher().polishCandidate(CreationMode.PRECISE, draftOutcome(), outline,
                sessionWith(journal), new StageUsage(), null);

        assertEquals(polishedText, result.text());
        assertTrue(result.polished());
        verify(polisherAgent, never()).polish(any(), any(), any(), any());
    }

    @Test
    void polisherFailureFallsBackButLedgerFailurePropagates() {
        StubJournal journal = new StubJournal();
        when(polisherAgent.polish(any(), any(), any(), any())).thenThrow(new RuntimeException("polisher down"));

        var fallback = polisher().polishCandidate(CreationMode.REFINED, draftOutcome(), outline,
                sessionWith(journal), new StageUsage(), null);
        assertFalse(fallback.polished());
        assertEquals(DRAFT_TEXT, fallback.text());

        BookLeaseLost leaseLost = new BookLeaseLost();
        org.mockito.Mockito.doThrow(leaseLost).when(polisherAgent).polish(any(), any(), any(), any());
        assertSame(leaseLost, assertThrows(BookLeaseLost.class,
                () -> polisher().polishCandidate(CreationMode.REFINED, draftOutcome(), outline,
                        sessionWith(journal), new StageUsage(), null)));
    }

    @Test
    void verifyNotApprovedFallsBackToOriginal() {
        StubJournal journal = new StubJournal();
        when(polisherAgent.polish(any(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色稿", 8L));
        when(criticAgent.verifyPolish(any(), any()))
                .thenReturn(new CriticAgent.ReviewResult(report(false), 6L));
        StageUsage usage = new StageUsage();

        var result = polisher().polishCandidate(CreationMode.REFINED, draftOutcome(), outline,
                sessionWith(journal), usage, null);

        assertFalse(result.polished());
        assertEquals(DRAFT_TEXT, result.text());
        assertEquals(14, usage.getTotalTokens(), "已耗 token 照常入账");
    }

    private static final class StubJournal implements CreationPipelineService.CandidateJournal {
        CreationPipelineService.CandidateCheckpoint recoverResult;
        final List<Write> writes = new ArrayList<>();

        record Write(StageCode stage, int round, Object artifact, long tokens, String checkedText, String hash) { }

        @Override public void renew() { }
        @Override public void write(StageCode stage, int round, Object artifact, long tokens, String checkedText, String resumeInputHash) {
            writes.add(new Write(stage, round, artifact, tokens, checkedText, resumeInputHash));
        }
        @Override public CreationPipelineService.CandidateCheckpoint recover(StageCode stage, int round, String inputHash) {
            return recoverResult;
        }
        @Override public long recordedTokens() { return 0; }
    }
}
