package com.linpj.novel.create.module.creation.pipeline.stage;

import com.linpj.novel.create.module.creation.pipeline.model.Issue;
import com.linpj.novel.create.module.worldstate.rule.RuleViolation;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/**
 * 评审决策簇（Task 8 自 CreationPipelineService 拆出）：作者反馈报告构造、
 * 分数缺省口径、重写触发规则（HIGH 强制 / MEDIUM 仅首轮且非紧缩）、
 * 预算触顶降级通过报告——纯函数，语义与拆分前逐条一致。
 */
class ReviewDecisionsTest {

    private ReviewReport reportWithSeverity(String... severities) {
        ReviewReport report = new ReviewReport();
        report.setIssues(java.util.Arrays.stream(severities).map(sev -> {
            Issue issue = new Issue();
            issue.setSeverity(sev);
            return issue;
        }).toList());
        return report;
    }

    @Test
    void authorFeedbackBuildsHighSeverityReport() {
        ReviewReport report = ReviewDecisions.authorFeedback("把结局改成开放式");

        assertEquals(1, report.getIssues().size());
        Issue issue = report.getIssues().get(0);
        assertEquals("HIGH", issue.getSeverity());
        assertEquals("AUTHOR_FEEDBACK", issue.getType());
        assertEquals("作者要求修订原稿", issue.getProblem());
        assertEquals("把结局改成开放式", issue.getSuggestion());
        assertNull(report.getOverallScore());
    }

    @Test
    void scoreOfDefaultsMissingScoreToZero() {
        ReviewReport scored = new ReviewReport();
        scored.setOverallScore(8);
        assertEquals(8, ReviewDecisions.scoreOf(scored));
        assertEquals(0, ReviewDecisions.scoreOf(new ReviewReport()));
    }

    @Test
    void shouldRewriteFollowsHighMediumAndTightenRules() {
        // HIGH：任何轮次、任何紧缩状态都强制重写
        assertTrue(ReviewDecisions.shouldRewrite(reportWithSeverity("HIGH"), 3, true));
        // MEDIUM：仅首轮且非紧缩（onlyHigh=false）时附建议重写 1 轮
        assertTrue(ReviewDecisions.shouldRewrite(reportWithSeverity("MEDIUM"), 1, false));
        assertFalse(ReviewDecisions.shouldRewrite(reportWithSeverity("MEDIUM"), 2, false));
        assertFalse(ReviewDecisions.shouldRewrite(reportWithSeverity("MEDIUM"), 1, true));
        // LOW / 无问题：不重写
        assertFalse(ReviewDecisions.shouldRewrite(reportWithSeverity("LOW"), 1, false));
        assertFalse(ReviewDecisions.shouldRewrite(new ReviewReport(), 1, false));
    }

    @Test
    void mergeRulesReturnsBaseUnchangedWhenNoBlocking() {
        ReviewReport base = new ReviewReport();
        base.setApproved(true);
        assertSame(base, ReviewDecisions.mergeRulesIntoReport(base, List.of()));
        assertSame(base, ReviewDecisions.mergeRulesIntoReport(base, null));
    }

    @Test
    void mergeRulesAppendsIssuesAndRejectsOnHighViolation() {
        ReviewReport base = new ReviewReport();
        base.setApproved(true);
        base.setOverallScore(9);
        RuleViolation high = violation("RC-X1", com.linpj.novel.create.module.worldstate.rule.RuleSeverity.HIGH, "证据原文");
        RuleViolation low = violation("RC-X2", com.linpj.novel.create.module.worldstate.rule.RuleSeverity.LOW, "轻微问题");

        ReviewReport merged = ReviewDecisions.mergeRulesIntoReport(base, List.of(high, low));

        assertFalse(merged.isApproved(), "HIGH 违规强制不通过");
        assertEquals(9, merged.getOverallScore());
        assertEquals(2, merged.getIssues().size());
        assertEquals("WORLD_RULE_RC-X1", merged.getIssues().get(0).getType());
        assertEquals("证据原文", merged.getIssues().get(0).getProblem());
        assertEquals("证据原文", merged.getIssues().get(0).getEvidence());

        // 仅 LOW 违规：保留原通过状态
        ReviewReport mergedLow = ReviewDecisions.mergeRulesIntoReport(base, List.of(low));
        assertTrue(mergedLow.isApproved());
    }

    private com.linpj.novel.create.module.worldstate.rule.RuleViolation violation(
            String ruleId, com.linpj.novel.create.module.worldstate.rule.RuleSeverity severity, String evidence) {
        var v = new com.linpj.novel.create.module.worldstate.rule.RuleViolation();
        v.setRuleId(ruleId);
        v.setSeverity(severity);
        v.setEvidence(evidence);
        return v;
    }

    @Test
    void degradedPassReviewIsApprovedWithScoreSevenAndZeroTokens() {
        var result = ReviewDecisions.degradedPassReview("预算触顶 L3：跳过评审");

        assertEquals(0, result.tokens());
        assertTrue(result.report().isApproved());
        assertEquals(7, result.report().getOverallScore());
        assertEquals("预算触顶 L3：跳过评审", result.report().getSummary());
    }
}
