package com.linpj.novel.create.module.creation.evaluation;

import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.common.utils.JsonUtil;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Badcase 导出（数据飞轮回灌口）：把一次失败评估固化为一条可回灌黄金数据集的
 * JSONL 用例——期望取实际报告值（approved 与分数精确值、实际出现的严重度集合），
 * 使该用例在后续回归中充当"不许再犯"的钉子。失败原因不在此行内（另行落日志），
 * 导出行本身即合法 GoldenCase（GoldenDataset.load 可直接解析）。
 */
public final class BadCaseExporter {

    private BadCaseExporter() {
    }

    /** 转换为JSON行 */
    public static String toJsonLine(GoldenCase original, ReviewReport actualReport, List<String> failures) {
        Integer score = actualReport == null ? null : actualReport.getOverallScore();
        Boolean approved = actualReport == null ? null : actualReport.isApproved();
        Set<String> severities = new LinkedHashSet<>();
        if (actualReport != null && actualReport.getIssues() != null) {
            actualReport.getIssues().forEach(issue -> {
                if (issue.getSeverity() != null) {
                    severities.add(issue.getSeverity());
                }
            });
        }
        GoldenCase exported = new GoldenCase(
                original.id(),
                original.draft(),
                new GoldenCase.Expectations(approved, score, score, List.copyOf(severities), List.of()));
        return JsonUtil.toJson(exported);
    }
}
