package com.linpj.novel.create.module.creation.evaluation;

import com.linpj.novel.create.module.creation.pipeline.model.Issue;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 黄金数据集评估（Task 10 切片 1）：数据集 JSONL 严格加载（坏行带行号报错）、
 * 期望判定（通过/分数区间/必需与禁止严重度）、缺报告即失败、汇总统计、
 * Badcase 导出为可回灌数据集的 JSONL 行。
 */
class GoldenEvaluationTest {

    private final GoldenEvaluator evaluator = new GoldenEvaluator();

    private ReviewReport report(boolean approved, Integer score, String... severities) {
        ReviewReport report = new ReviewReport();
        report.setApproved(approved);
        report.setOverallScore(score);
        report.setIssues(java.util.Arrays.stream(severities).map(sev -> {
            Issue issue = new Issue();
            issue.setSeverity(sev);
            return issue;
        }).toList());
        return report;
    }

    private GoldenCase caseOf(String id, Boolean expectedApproved, Integer min, Integer max,
                              List<String> required, List<String> forbidden) {
        return new GoldenCase(id, "正文草稿", new GoldenCase.Expectations(
                expectedApproved, min, max, required, forbidden));
    }

    @Test
    void loadDefaultDatasetParsesSeedCases() {
        List<GoldenCase> cases = GoldenDataset.loadDefault();
        assertTrue(cases.size() >= 3, "种子数据集至少 3 例");
        assertEquals(cases.stream().map(GoldenCase::id).distinct().count(), cases.size(), "case id 唯一");
    }

    @Test
    void loaderSkipsBlankAndCommentLines() throws Exception {
        String jsonl = "\n# 注释行\n"
                + "{\"id\":\"c1\",\"draft\":\"x\",\"expectations\":{\"expectedApproved\":true,\"minScore\":7}}\n"
                + "\n"
                + "{\"id\":\"c2\",\"draft\":\"y\",\"expectations\":{}}\n";
        List<GoldenCase> cases = GoldenDataset.load(
                new ByteArrayInputStream(jsonl.getBytes(StandardCharsets.UTF_8)));
        assertEquals(2, cases.size());
        assertEquals("c1", cases.get(0).id());
        assertEquals(Boolean.TRUE, cases.get(0).expectations().expectedApproved());
    }

    @Test
    void loaderRejectsMalformedLineWithLineNumber() {
        String jsonl = "{\"id\":\"c1\",\"draft\":\"x\",\"expectations\":{}}\n不是JSON\n";
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> GoldenDataset.load(new ByteArrayInputStream(jsonl.getBytes(StandardCharsets.UTF_8))));
        assertTrue(e.getMessage().contains("2"), "错误信息应带行号: " + e.getMessage());
    }

    @Test
    void evaluatorPassesWhenAllExpectationsMatch() {
        var c = caseOf("ok", true, 7, 10, List.of("LOW"), List.of("HIGH"));
        var result = evaluator.evaluate(c, report(true, 9, "LOW"));
        assertTrue(result.passed(), () -> String.join(";", result.failures()));
    }

    @Test
    void evaluatorReportsEachMismatch() {
        var c = caseOf("bad", true, 8, 10, List.of("MEDIUM"), List.of("HIGH"));
        var result = evaluator.evaluate(c, report(false, 5, "HIGH"));
        assertFalse(result.passed());
        assertTrue(result.failures().size() >= 3, "应指出多条不匹配: " + result.failures());
    }

    @Test
    void evaluatorTreatsMissingReportAndScoreAsFailures() {
        var c = caseOf("missing", true, 7, null, List.of(), List.of());
        assertFalse(evaluator.evaluate(c, null).passed());
        assertFalse(evaluator.evaluate(c, report(true, null)).passed());
    }

    @Test
    void summaryCountsPassAndMissingReports() {
        var good = caseOf("good", true, 7, null, List.of(), List.of());
        var absent = caseOf("absent", true, 7, null, List.of(), List.of());
        var summary = evaluator.evaluateAll(List.of(good, absent),
                Map.of("good", report(true, 8)));

        assertEquals(2, summary.total());
        assertEquals(1, summary.passed());
        assertEquals(List.of("absent"), summary.failedCaseIds());
    }

    @Test
    void badCaseExportProducesParseableJsonLine() {
        var c = caseOf("bad-1", true, 7, null, List.of(), List.of("HIGH"));
        var result = evaluator.evaluate(c, report(false, 4, "HIGH"));

        String line = BadCaseExporter.toJsonLine(c, report(false, 4, "HIGH"), result.failures());

        assertFalse(line.contains("\n"));
        List<GoldenCase> reparsed = assertDoesNotThrowList(line);
        assertEquals("bad-1", reparsed.get(0).id());
    }

    private List<GoldenCase> assertDoesNotThrowList(String line) {
        return org.junit.jupiter.api.Assertions.assertDoesNotThrow(
                () -> GoldenDataset.load(new ByteArrayInputStream(line.getBytes(StandardCharsets.UTF_8))));
    }
}
