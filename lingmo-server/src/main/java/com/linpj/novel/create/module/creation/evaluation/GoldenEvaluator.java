package com.linpj.novel.create.module.creation.evaluation;

import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 黄金评估器（确定性口径，无模型调用）：用例期望 vs 实际 ReviewReport 的逐项判定。
 * 缺报告、缺分数均记失败（宁可判失败不可误判通过，与主链路"故障降级"哲学相对：
 * 评估侧的假绿会污染基线，必须显式失败）。
 */
public final class GoldenEvaluator {

    /** 单例判定结果：失败原因逐条列出（供 Badcase 回灌定位）。 */
    public record EvaluationResult(String caseId, boolean passed, List<String> failures) {
    }

    /** 批量汇总：总数/通过数/失败用例 id（保持数据集顺序）。 */
    public record Summary(int total, int passed, List<String> failedCaseIds) {
    }

    /** 评估 */
    public EvaluationResult evaluate(GoldenCase goldenCase, ReviewReport report) {
        List<String> failures = new ArrayList<>();
        if (report == null) {
            failures.add("缺少评审报告");
            return new EvaluationResult(goldenCase.id(), false, List.copyOf(failures));
        }
        GoldenCase.Expectations expected = goldenCase.expectations() == null
                ? new GoldenCase.Expectations(null, null, null, null, null)
                : goldenCase.expectations();

        if (expected.expectedApproved() != null && expected.expectedApproved() != report.isApproved()) {
            failures.add("通过判定不符: 期望 " + expected.expectedApproved() + " 实际 " + report.isApproved());
        }
        Integer score = report.getOverallScore();
        if (expected.minScore() != null && (score == null || score < expected.minScore())) {
            failures.add("分数低于下限: 期望 >= " + expected.minScore() + " 实际 " + score);
        }
        if (expected.maxScore() != null && (score == null || score > expected.maxScore())) {
            failures.add("分数高于上限: 期望 <= " + expected.maxScore() + " 实际 " + score);
        }

        Set<String> actualSeverities = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        if (report.getIssues() != null) {
            report.getIssues().forEach(issue -> {
                if (issue.getSeverity() != null) {
                    actualSeverities.add(issue.getSeverity());
                }
            });
        }
        if (expected.requiredSeverities() != null) {
            for (String required : expected.requiredSeverities()) {
                if (!actualSeverities.contains(required)) {
                    failures.add("缺少必需严重度: " + required);
                }
            }
        }
        if (expected.forbiddenSeverities() != null) {
            for (String forbidden : expected.forbiddenSeverities()) {
                if (actualSeverities.contains(forbidden)) {
                    failures.add("出现禁止严重度: " + forbidden);
                }
            }
        }
        return new EvaluationResult(goldenCase.id(), failures.isEmpty(), List.copyOf(failures));
    }

    /** 评估全部 */
    public Summary evaluateAll(List<GoldenCase> cases, Map<String, ReviewReport> reportsByCaseId) {
        int passed = 0;
        List<String> failedIds = new ArrayList<>();
        for (GoldenCase goldenCase : cases) {
            EvaluationResult result = evaluate(goldenCase, reportsByCaseId.get(goldenCase.id()));
            if (result.passed()) {
                passed++;
            } else {
                failedIds.add(goldenCase.id());
            }
        }
        return new Summary(cases.size(), passed, List.copyOf(failedIds));
    }
}
