package com.linpj.novel.create.module.creation.evaluation;

import java.util.List;

/**
 * 黄金数据集用例（Task 10 评估飞轮）：一条用例 = 草稿输入 + 对评审报告的期望。
 * expectations 各字段可空 = 不约束该维。JSONL 一行一条（见 GoldenDataset）。
 */
public record GoldenCase(String id, String draft, Expectations expectations) {

    /** 对 ReviewReport 的确定性期望（无模型依赖的离线判定口径）。 */
    public record Expectations(Boolean expectedApproved, Integer minScore, Integer maxScore,
                               List<String> requiredSeverities, List<String> forbiddenSeverities) {
    }
}
