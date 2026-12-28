package com.linpj.novel.create.module.creation.pipeline.stage;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.pipeline.model.Issue;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.worldstate.rule.RuleSeverity;
import com.linpj.novel.create.module.worldstate.rule.RuleViolation;

import java.util.ArrayList;
import java.util.List;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/**
 * 评审决策纯函数簇（Task 8 自 CreationPipelineService 拆出）：作者反馈报告构造、
 * 分数缺省口径、重写触发规则、预算触顶降级通过报告。无状态、无外部依赖，
 * 语义与拆分前逐条一致（设计 3.3 重写规则 + M5-F1 预算紧缩通道）。
 */
public final class ReviewDecisions {

    private ReviewDecisions() {
    }

    /** 作者Feedback */
    public static ReviewReport authorFeedback(String text) {
        var issue = new Issue();
        issue.setSeverity("HIGH");
        issue.setType("AUTHOR_FEEDBACK");
        issue.setProblem("作者要求修订原稿");
        issue.setSuggestion(text);
        var report = new ReviewReport();
        report.setIssues(List.of(issue));
        return report;
    }

    /** 评分 */
    public static int scoreOf(ReviewReport report) {
        return report.getOverallScore() == null ? 0 : report.getOverallScore();
    }

    /**
     * 重写触发规则（设计 3.3）：
     * 存在 HIGH -> 强制重写；仅 MEDIUM -> 附建议重写 1 轮；仅 LOW -> 直接通过。
     * 预算紧缩（L2，M5-F1）：MEDIUM 触发通道关闭——只修致命问题，紧缩期不做打磨性重写。
     */
    public static boolean shouldRewrite(ReviewReport report, int round, boolean onlyHigh) {
        if (report.hasHighIssue()) {
            return true;
        }
        return !onlyHigh && report.hasMediumIssue() && round == 1;
    }

    /** 阻塞级违规并入 Critic 报告（同构 Issue；HIGH 违规强制 approved=false） */
    public static ReviewReport mergeRulesIntoReport(ReviewReport base, List<RuleViolation> blocking) {
        if (blocking == null || blocking.isEmpty()) {
            return base;
        }
        ReviewReport merged = new ReviewReport();
        merged.setApproved(base.isApproved());
        merged.setOverallScore(base.getOverallScore());
        merged.setSummary(base.getSummary() == null ? "" : base.getSummary());
        List<Issue> issues = base.getIssues() == null ? new ArrayList<>() : new ArrayList<>(base.getIssues());
        boolean anyHigh = false;
        for (RuleViolation violation : blocking) {
            Issue issue = new Issue();
            issue.setSeverity(violation.getSeverity().name());
            issue.setType("WORLD_RULE_" + violation.getRuleId());
            issue.setProblem(violation.getEvidence());
            issue.setEvidence(violation.getEvidence());
            issue.setSuggestion(violation.getSuggestion());
            issues.add(issue);
            anyHigh = anyHigh || violation.getSeverity() == RuleSeverity.HIGH;
        }
        merged.setIssues(issues);
        if (anyHigh) {
            merged.setApproved(false);
        }
        return merged;
    }

    /** 预算触顶时的降级通过报告（approved=true + 降级标注，冒泡 degraded 由 budget.markDegraded 承担） */
    public static CriticAgent.ReviewResult degradedPassReview(String summary) {
        ReviewReport fallback = new ReviewReport();
        fallback.setApproved(true);
        fallback.setOverallScore(7);
        fallback.setSummary(summary);
        return new CriticAgent.ReviewResult(fallback, 0);
    }
}
