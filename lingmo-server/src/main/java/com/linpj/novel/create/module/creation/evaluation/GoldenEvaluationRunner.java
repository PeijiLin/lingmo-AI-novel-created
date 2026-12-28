package com.linpj.novel.create.module.creation.evaluation;

import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 黄金评估运行器（Task 10 切片 2）：逐例调用评审源回放产出报告 → 确定性判定 →
 * 基线汇总。评审源可插拔（回放既有记录、脚本化评审或真实 Critic，见 CriticGoldenReviewer）；
 * 单例评审异常只记该例失败不中断整批（与恢复循环同隔离哲学）。
 */
public final class GoldenEvaluationRunner {

    /** 基线汇总：失败例同时产出 Badcase 回灌行（见 BadCaseExporter）。 */
    public record BaselineReport(int total, int passed, double passRate,
                                 List<String> failedCaseIds, List<String> badCaseLines,
                                 List<GoldenEvaluator.EvaluationResult> results) {

        /** 归档用单行基线摘要：黄金基线 通过数/总数 通过率 失败列表。 */
        public String renderSummary() {
            return "黄金基线 passed=" + passed + "/" + total
                    + String.format(" passRate=%.3f", passRate)
                    + " failed=" + failedCaseIds;
        }
    }

    /** GoldenEvaluator类 */
    private final GoldenEvaluator evaluator;
    /** reviewer */
    private final Function<GoldenCase, ReviewReport> reviewer;

    public GoldenEvaluationRunner(GoldenEvaluator evaluator, Function<GoldenCase, ReviewReport> reviewer) {
        this.evaluator = evaluator;
        this.reviewer = reviewer;
    }

    /** 运行 */
    public BaselineReport run(List<GoldenCase> cases) {
        List<GoldenEvaluator.EvaluationResult> results = new ArrayList<>();
        List<String> badCaseLines = new ArrayList<>();
        int passed = 0;
        for (GoldenCase goldenCase : cases) {
            ReviewReport report;
            GoldenEvaluator.EvaluationResult result;
            try {
                report = reviewer.apply(goldenCase);
                result = evaluator.evaluate(goldenCase, report);
            } catch (RuntimeException e) {
                report = null;
                result = new GoldenEvaluator.EvaluationResult(goldenCase.id(), false,
                        List.of("评审异常: " + e.getMessage()));
            }
            results.add(result);
            if (result.passed()) {
                passed++;
            } else {
                badCaseLines.add(BadCaseExporter.toJsonLine(goldenCase, report, result.failures()));
            }
        }
        List<String> failedIds = results.stream()
                .filter(r -> !r.passed())
                .map(GoldenEvaluator.EvaluationResult::caseId)
                .toList();
        double passRate = cases.isEmpty() ? 0.0 : (double) passed / cases.size();
        return new BaselineReport(cases.size(), passed, passRate,
                List.copyOf(failedIds), List.copyOf(badCaseLines), List.copyOf(results));
    }
}
