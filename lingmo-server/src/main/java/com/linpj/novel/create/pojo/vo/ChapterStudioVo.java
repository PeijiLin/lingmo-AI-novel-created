package com.linpj.novel.create.pojo.vo;

import java.time.Instant;
import java.util.List;

/**
 * 章节创作台聚合读模型：一屏渲染稿纸、版本、审校、裁定与可执行动作。
 */
public record ChapterStudioVo(
        Chapter chapter,
        Versions versions,
        WorkingCopy workingCopy,
        Review review,
        List<Issue> issues,
        Capabilities capabilities,
        Decision decision,
        Canon canon,
        Comparison comparison,
        List<Annotation> annotations,
        Published published) {

    public record Chapter(int ordinal, String chapterKey, String title, String objective, String plotTurn,
                          String status, int targetWords, String qualityMode, int actualWords) {
    }

    public record Versions(Long candidateId, Integer candidateRevision, Long finalDraftId, Long finalRevision,
                           boolean hasCandidate) {
    }

    /** 工作副本视图；无副本时 revision=0，content 回退为当前候选正文。 */
    public record WorkingCopy(long revision, String content, int wordCount, Instant updatedAt,
                              Long baseCandidateId, boolean dirty) {
    }

    public record Review(String status, boolean stale, Integer overallScore, Boolean approved, String summary,
                         List<Dimension> dimensions, int issueCount, int highCount, Long reviewedRevision) {
    }

    public record Dimension(String code, String label, double score, double max) {
    }

    public record Issue(String id, String source, String severity, String type, String evidence, String problem,
                        String suggestion, Anchor anchor, boolean resolved, String resolution) {
    }

    public record Anchor(int paragraph, int start, int end, boolean verified) {
    }

    public record Capabilities(boolean canEdit, boolean canAdopt, boolean canPublish, String primaryAction,
                               List<Blocker> blockedReasons) {
    }

    public record Blocker(String code, String message, String issueId) {
    }

    /** 连续性裁定卡：待裁定冲突或已裁定结果。 */
    public record Decision(String issueId, String checkId, String kicker, String title, String description,
                           String evidence, String reason, boolean resolved, String resolvedPlan,
                           String resolvedNote, List<DecisionOption> options) {
    }

    public record DecisionOption(String plan, String name, String sub, String description, String risk,
                                 String meta) {
    }

    /** 正典同步状态：NOT_SYNCED / SYNCING / SYNCED / FAILED。 */
    public record Canon(String status, String message, Long settlementId, String coreStatus,
                        String ragStatus, String wikiStatus) {
    }

    /** 版本对照材料：候选正文与定稿正文（定稿未生成时 finalText 为空）。 */
    public record Comparison(String candidateText, String finalText, boolean hasFinal) {
    }

    /** 作者标注：段落锚点 + 选中引文 + 批注。 */
    public record Annotation(long id, int paragraph, String quote, String note, Instant createdAt) {
    }

    /** 发布状态：当前定稿版本是否已经发布为读者可见章节。 */
    public record Published(boolean published, Long chapterId, Integer contentRevision) {
    }

    /** 引用来源（候选冻结快照里的证据）：正典页/知识库片段/前文正文，可追溯。 */
    public record Reference(String kind, Long id, Integer seq, Long pageId, Long anchorId,
                             Integer chapterOrdinal, String sourceVersion, String text) {
    }
}
