package com.linpj.novel.create.module.creation.pipeline.model;

import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 六维评审摘要：SSE `event: stage` 的 stage.review 载荷，也是 run 详情里的评审摘要。
 * 绝对分仅作门槛展示；低于阈值的维度单独列出，供前端点朱砂（ADR-6：不做跨稿绝对分比较）。
 */
@Data
public class ReviewDigest implements Serializable {

    /** 前端墨评横条的朱砂阈值（0-5 分制，低于 3 视为需关注） */
    public static final int LOW_SCORE_THRESHOLD = 3;

    /** 是否已批准 */
    private boolean approved;
    /** overall评分 */
    private Integer overallScore;
    /** 读取评分 */
    private Integer readOnScore;
    /** 摘要 */
    private String summary;
    /** 评分映射 */
    private Map<String, Integer> scores = new LinkedHashMap<>();
    /** lowDimensions列表 */
    private List<String> lowDimensions = new ArrayList<>();
    /** 问题列表 */
    private List<Issue> issues = new ArrayList<>();

    /** from */
    public static ReviewDigest from(ReviewReport report) {
        ReviewDigest digest = new ReviewDigest();
        if (report == null) {
            return digest;
        }
        digest.setApproved(report.isApproved());
        digest.setOverallScore(report.getOverallScore());
        digest.setReadOnScore(report.getReadOnScore());
        digest.setSummary(report.getSummary());
        if (report.getDimensionScores() != null) {
            Map<String, Integer> ordered = new LinkedHashMap<>();
            for (String dimension : ReviewReport.DIMENSIONS) {
                Integer score = report.getDimensionScores().get(dimension);
                if (score == null) {
                    continue;
                }
                ordered.put(dimension, score);
                if (score < LOW_SCORE_THRESHOLD) {
                    digest.getLowDimensions().add(dimension);
                }
            }
            digest.setScores(ordered);
        }
        if (report.getIssues() != null) {
            digest.setIssues(new ArrayList<>(report.getIssues()));
        }
        return digest;
    }
}
