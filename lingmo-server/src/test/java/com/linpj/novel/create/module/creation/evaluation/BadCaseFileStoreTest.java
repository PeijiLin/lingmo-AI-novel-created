package com.linpj.novel.create.module.creation.evaluation;

import com.linpj.novel.create.module.creation.pipeline.model.Issue;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Badcase 持久化（Task 10 切片 3）：JSONL 追加落盘、case id 去重（不双写）、
 * 人工裁定期望覆盖实际值后回灌语义不变（仍是合法 GoldenCase)、
 * 基线 Badcase 行批量入仓只补新增。
 */
class BadCaseFileStoreTest {

    @TempDir
    Path tempDir;

    private ReviewReport report(boolean approved, int score, String... severities) {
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

    private GoldenCase goldenCase(String id) {
        return new GoldenCase(id, "草稿-" + id,
                new GoldenCase.Expectations(true, 7, null, List.of(), List.of()));
    }

    @Test
    void recordAppendsParseableLineAndDedupesById() throws Exception {
        Path file = tempDir.resolve("badcases.jsonl");
        BadCaseFileStore store = new BadCaseFileStore(file);

        assertTrue(store.record(BadCaseExporter.toJsonLine(goldenCase("bad-1"), report(false, 4, "HIGH"), List.of("分数低于下限"))));
        assertFalse(store.record(BadCaseExporter.toJsonLine(goldenCase("bad-1"), report(false, 4, "HIGH"), List.of("重复"))));

        List<GoldenCase> loaded = store.loadAll();
        assertEquals(1, loaded.size());
        assertEquals("bad-1", loaded.get(0).id());
    }

    @Test
    void recordWithHumanVerdictPreservesExpectations() {
        Path file = tempDir.resolve("badcases.jsonl");
        BadCaseFileStore store = new BadCaseFileStore(file);
        var humanVerdict = new GoldenCase.Expectations(false, null, 6, List.of("HIGH"), List.of());

        boolean added = store.record(goldenCase("human-1"), report(true, 7), humanVerdict);
        assertTrue(added);

        GoldenCase loaded = store.loadAll().get(0);
        assertEquals(false, loaded.expectations().expectedApproved());
        assertEquals(6, loaded.expectations().maxScore());
        assertEquals(List.of("HIGH"), loaded.expectations().requiredSeverities());
    }

    @Test
    void persistBaselineLinesOnlyAppendsNewCases() throws Exception {
        Path file = tempDir.resolve("badcases.jsonl");
        BadCaseFileStore store = new BadCaseFileStore(file);
        store.record(BadCaseExporter.toJsonLine(goldenCase("bad-1"), report(false, 4), List.of()));

        String line2 = BadCaseExporter.toJsonLine(goldenCase("bad-2"), report(false, 3, "HIGH"), List.of());
        String line1Again = BadCaseExporter.toJsonLine(goldenCase("bad-1"), report(false, 4), List.of());
        int added = store.persistLines(List.of(line1Again, line2));

        assertEquals(1, added);
        assertEquals(2, store.loadAll().size());
        assertEquals(2, Files.readAllLines(file, StandardCharsets.UTF_8).size());
    }

    @Test
    void loadAllOnMissingFileReturnsEmpty() {
        assertTrue(new BadCaseFileStore(tempDir.resolve("missing.jsonl")).loadAll().isEmpty());
    }
}
