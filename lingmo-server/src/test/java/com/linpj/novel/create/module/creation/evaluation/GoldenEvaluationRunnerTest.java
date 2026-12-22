package com.linpj.novel.create.module.creation.evaluation;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 黄金评估运行器（Task 10 切片 2）：逐例回放评审源产出报告、逐例隔离失败、
 * 基线汇总（通过数/通过率/失败 id/Badcase 回灌行）、Critic 回放适配器构造最小上下文。
 */
class GoldenEvaluationRunnerTest {

    private ReviewReport report(boolean approved, int score) {
        ReviewReport report = new ReviewReport();
        report.setApproved(approved);
        report.setOverallScore(score);
        report.setIssues(List.of());
        return report;
    }

    private GoldenCase goldenCase(String id) {
        return new GoldenCase(id, "草稿-" + id,
                new GoldenCase.Expectations(true, 7, null, List.of(), List.of()));
    }

    @Test
    void runnerIsolatesPerCaseFailuresAndExportsBadCases() {
        List<GoldenCase> cases = List.of(goldenCase("pass"), goldenCase("fail"), goldenCase("boom"));
        Map<String, ReviewReport> scripted = Map.of(
                "pass", report(true, 9),
                "fail", report(false, 4));
        GoldenEvaluationRunner runner = new GoldenEvaluationRunner(new GoldenEvaluator(),
                c -> {
                    if ("boom".equals(c.id())) {
                        throw new RuntimeException("reviewer down");
                    }
                    return scripted.get(c.id());
                });

        var baseline = runner.run(cases);

        assertEquals(3, baseline.total());
        assertEquals(1, baseline.passed());
        assertEquals(List.of("fail", "boom"), baseline.failedCaseIds());
        assertEquals(1.0 / 3.0, baseline.passRate(), 1e-9);
        assertEquals(2, baseline.badCaseLines().size());
        // Badcase 行可直接回灌数据集解析
        String joined = String.join("\n", baseline.badCaseLines());
        var reparsed = org.junit.jupiter.api.Assertions.assertDoesNotThrow(
                () -> GoldenDataset.load(new ByteArrayInputStream(joined.getBytes(StandardCharsets.UTF_8))));
        assertEquals(List.of("fail", "boom"), reparsed.stream().map(GoldenCase::id).toList());
    }

    @Test
    void runnerTreatsNullReportAsFailure() {
        GoldenEvaluationRunner runner = new GoldenEvaluationRunner(new GoldenEvaluator(), c -> null);

        var baseline = runner.run(List.of(goldenCase("null-report")));

        assertEquals(0, baseline.passed());
        assertEquals(List.of("null-report"), baseline.failedCaseIds());
        assertTrue(baseline.results().get(0).failures().stream().anyMatch(f -> f.contains("缺少")));
    }

    @Test
    void renderSummaryContainsBaselineLine() {
        GoldenEvaluationRunner runner = new GoldenEvaluationRunner(new GoldenEvaluator(),
                c -> report(true, 9));

        String rendered = runner.run(List.of(goldenCase("a"), goldenCase("b"))).renderSummary();

        assertTrue(rendered.contains("黄金基线"));
        assertTrue(rendered.contains("2/2"));
    }

    @Test
    void criticReviewerBuildsMinimalContextAndDelegates() {
        CriticAgent criticAgent = mock(CriticAgent.class);
        ReviewReport expected = report(true, 8);
        when(criticAgent.review(any(CriticContext.class)))
                .thenReturn(new CriticAgent.ReviewResult(expected, 12L));
        CriticGoldenReviewer reviewer = new CriticGoldenReviewer(criticAgent);

        ReviewReport actual = reviewer.apply(goldenCase("critic-case"));

        assertEquals(expected, actual);
        ArgumentCaptor<CriticContext> captor = ArgumentCaptor.forClass(CriticContext.class);
        org.mockito.Mockito.verify(criticAgent).review(captor.capture());
        assertEquals("草稿-critic-case", captor.getValue().getDraft());
    }

    @Test
    void criticReviewerReturnsNullWhenAgentReturnsNull() {
        CriticAgent criticAgent = mock(CriticAgent.class);
        when(criticAgent.review(any(CriticContext.class))).thenReturn(null);

        assertNull(new CriticGoldenReviewer(criticAgent).apply(goldenCase("x")));
    }
}
