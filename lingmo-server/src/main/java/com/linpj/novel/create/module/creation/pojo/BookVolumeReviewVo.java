package com.linpj.novel.create.module.creation.pojo;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** L5 卷末审查报告视图：范围元数据 + 已合并的问题列表（确定性与模型两路）。 */
public record BookVolumeReviewVo(long id, long bookId, long runId, long planId, UUID volumeKey,
                                 int startOrdinal, int endOrdinal, boolean scopeComplete,
                                 String initiator, String status, int version,
                                 String failureCode, String failureReason, Report report,
                                 Instant createdAt, Instant updatedAt) {

    /** Report记录类 */
    public record Report(String summary, List<Issue> deterministicIssues, List<Issue> modelIssues,
                         int blockingCount, int warningCount, int infoCount) {}

    /** 问题记录类 */
    public record Issue(String source, String kind, String severity, int chapterOrdinal,
                        List<Integer> relatedOrdinals, Long candidateId, Integer candidateRevision,
                        String quote, boolean quoteVerified, String description) {}
}
