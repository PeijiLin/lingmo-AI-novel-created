package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.common.config.properties.PipelineBudgetProperties;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.worldstate.rule.RuleCheckContext;
import com.linpj.novel.create.module.worldstate.rule.RuleCheckResult;
import com.linpj.novel.create.module.worldstate.rule.RuleViolation;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.worldstate.rule.RuleChecker;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * 候选评审簇（Task 8 自 CreationPipelineService 拆出）：检查点命中免调用模型、
 * 未命中经 journal 录制评审并落账、规则校验失败/阻塞双路拒绝、
 * 账本层异常（租约丢失/数据访问）原样透传不包装、普通运行时异常包装为 CandidateRejected。
 */
class CandidateReviewerTest {

    private static final String DRAFT = "候选正文一章";
    private static final int ROUND = 1;
    private static final int RULE_ROUND = 97;

    private final CriticAgent criticAgent = mock(CriticAgent.class);
    private final RuleChecker ruleChecker = mock(RuleChecker.class);
    private final BookCreationSnapshot snapshot = mock(BookCreationSnapshot.class);
    private final ChapterOutline outline = new ChapterOutline();

    private CandidateReviewer reviewer() {
        return new CandidateReviewer(criticAgent, ruleChecker, new CandidateCheckpointStore(null), RULE_ROUND);
    }

    private CandidateSession sessionWith(StubJournal journal) {
        when(snapshot.critic(any(), any())).thenReturn(mock(CriticContext.class));
        when(snapshot.rules(any(), any())).thenReturn(mock(RuleCheckContext.class));
        return new CandidateSession(snapshot, journal);
    }

    private RuleCheckResult rulesPassing() {
        RuleCheckResult rules = mock(RuleCheckResult.class);
        when(rules.getBlocking()).thenReturn(List.of());
        when(rules.getShadow()).thenReturn(List.of());
        when(rules.getExecutedRules()).thenReturn(java.util.Set.of("RC-1"));
        when(rules.getFailedRules()).thenReturn(java.util.Set.of());
        when(rules.hasBlocking()).thenReturn(false);
        return rules;
    }

    private ReviewReport scoredReport(int score) {
        ReviewReport report = new ReviewReport();
        report.setOverallScore(score);
        report.setApproved(score >= 7);
        report.setIssues(List.of());
        return report;
    }

    @Test
    void restoredReviewSkipsModelCallButStillRunsRules() {
        StubJournal journal = new StubJournal();
        ReviewReport savedReport = scoredReport(9);
        journal.recoverResult = new CreationPipelineService.CandidateCheckpoint(
                JsonUtil.toJson(savedReport), CandidateCheckpointStore.textHash(DRAFT));
        RuleCheckResult passing = rulesPassing();
        when(ruleChecker.check(any())).thenReturn(passing);
        StageUsage usage = new StageUsage();

        var result = reviewer().reviewCandidate(DRAFT, outline, ROUND, sessionWith(journal), usage, null);

        verify(criticAgent, never()).review(any());
        assertEquals(9, result.report().getOverallScore());
        assertEquals(0, result.tokens());
        assertEquals(1, usage.getStages());
    }

    @Test
    void freshReviewIsRecordedToJournalAndUsage() {
        StubJournal journal = new StubJournal();
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(scoredReport(8), 50));
        RuleCheckResult passing = rulesPassing();
        when(ruleChecker.check(any())).thenReturn(passing);
        StageUsage usage = new StageUsage();

        var result = reviewer().reviewCandidate(DRAFT, outline, ROUND, sessionWith(journal), usage, null);

        assertEquals(50, result.tokens());
        assertEquals(50, usage.getTotalTokens());
        assertTrue(journal.writes.containsKey(StageCode.CRITIC + ":" + ROUND), "评审须落账 journal");
    }

    @Test
    void ledgerExceptionsPropagateUnwrapped() {
        StubJournal journal = new StubJournal();
        BookLeaseLost leaseLost = new BookLeaseLost();
        when(criticAgent.review(any())).thenThrow(leaseLost);
        CandidateSession session = sessionWith(journal);

        assertSame(leaseLost, assertThrows(BookLeaseLost.class,
                () -> reviewer().reviewCandidate(DRAFT, outline, ROUND, session, new StageUsage(), null)));

        DataAccessException dbDown = new DataAccessException("db down") { };
        // doThrow 打桩：避免打桩期回放上一条 thenThrow(leaseLost)
        org.mockito.Mockito.doThrow(dbDown).when(criticAgent).review(any());
        assertSame(dbDown, assertThrows(DataAccessException.class,
                () -> reviewer().reviewCandidate(DRAFT, outline, ROUND, session, new StageUsage(), null)));
    }

    @Test
    void ordinaryReviewFailureWrappedAsCandidateRejected() {
        StubJournal journal = new StubJournal();
        when(criticAgent.review(any())).thenThrow(new RuntimeException("model exploded"));

        var e = assertThrows(CreationPipelineService.CandidateRejected.class,
                () -> reviewer().reviewCandidate(DRAFT, outline, ROUND, sessionWith(journal), new StageUsage(), null));
        assertEquals("候选审查无法完成", e.getMessage());
    }

    @Test
    void ruleFailureAndBlockingRejectAndBlock() {
        StubJournal journal = new StubJournal();
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(scoredReport(9), 10));
        RuleCheckResult failed = rulesPassing();
        when(failed.getFailedRules()).thenReturn(java.util.Set.of("RC-BROKEN"));
        when(ruleChecker.check(any())).thenReturn(failed);
        CandidateSession session = sessionWith(journal);

        var e = assertThrows(CreationPipelineService.CandidateRejected.class,
                () -> reviewer().reviewCandidate(DRAFT, outline, ROUND, session, new StageUsage(), null));
        assertEquals("候选规则校验无法完成", e.getMessage());

        // 阻塞违规：会话 blocked 置位且报告强制不通过（真实违规对象：合并逻辑需要 severity 名）
        RuleViolation violation = new RuleViolation();
        violation.setRuleId("RC-BLOCK");
        violation.setSeverity(com.linpj.novel.create.module.worldstate.rule.RuleSeverity.LOW);
        violation.setEvidence("阻塞证据");
        violation.setSuggestion("请修订");
        RuleCheckResult blocking = rulesPassing();
        when(blocking.getBlocking()).thenReturn(List.of(violation));
        when(blocking.hasBlocking()).thenReturn(true);
        when(ruleChecker.check(any())).thenReturn(blocking);
        var result = reviewer().reviewCandidate(DRAFT, outline, ROUND, session, new StageUsage(), null);
        assertTrue(session.blocked);
        assertFalse(result.report().isApproved());
    }

    @Test
    void exhaustedBudgetRejectsBeforeModelCall() {
        StubJournal journal = new StubJournal();
        PipelineBudgetProperties props = new PipelineBudgetProperties();
        props.getChapter().setMaxTokens(100);
        props.getChapter().setMaxElapsedMs(0);
        StageUsage usage = new StageUsage();
        usage.addTokens(100); // L3
        ChapterBudget budget = new ChapterBudget(props.getChapter(), usage, System.currentTimeMillis());

        var e = assertThrows(CreationPipelineService.CandidateRejected.class,
                () -> reviewer().reviewCandidate(DRAFT, outline, ROUND, sessionWith(journal), usage, budget));
        assertEquals("预算不足，无法完成候选审查", e.getMessage());
        verify(criticAgent, never()).review(any());
    }

    /** 账本桩：model 走接口默认（直接执行），recover/write 可观测。 */
    private static final class StubJournal implements CreationPipelineService.CandidateJournal {
        CreationPipelineService.CandidateCheckpoint recoverResult;
        final Map<String, Object> writes = new java.util.LinkedHashMap<>();

        @Override public void renew() { }
        @Override public void write(StageCode stage, int round, Object artifact, long tokens, String checkedText, String resumeInputHash) {
            writes.put(stage + ":" + round, artifact);
        }
        @Override public CreationPipelineService.CandidateCheckpoint recover(StageCode stage, int round, String inputHash) {
            return recoverResult;
        }
        @Override public long recordedTokens() { return 0; }
    }
}
