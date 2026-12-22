package com.linpj.novel.create.module.creation.mapper;

import org.apache.ibatis.annotations.AutomapConstructor;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** L5 卷末审查账本：版本化报告行 + 输入组装查询（章节卡、候选连续性）。 */
@Mapper
public interface BookVolumeReviewMapper {

    record NewReview(long bookId, long runId, long planId, UUID volumeKey, int startOrdinal, int endOrdinal,
                     boolean scopeComplete, String initiator, String actionId, int version,
                     String inputFingerprint, String inputDigest) {}

    record Row(long id, long bookId, long runId, long planId, UUID volumeKey, int startOrdinal, int endOrdinal,
               boolean scopeComplete, String initiator, String actionId, Long executionTaskId, String status,
               int version, String inputFingerprint, String inputDigest, String report,
               String failureCode, String failureReason, Instant createdAt, Instant updatedAt) {
        @AutomapConstructor
        public Row {}
    }

    /** 候选连续性原文：state 仅在复核通过时非空（schemaVersion=1），report 为完整检查报告。 */
    record CandidateContinuity(String state, String report) {
        @AutomapConstructor
        public CandidateContinuity {}
    }

    Long insert(@Param("review") NewReview review);

    int bindTask(@Param("id") long id, @Param("taskId") long taskId);

    Row findById(@Param("id") long id);

    Row lockById(@Param("id") long id);

    Row findLatest(@Param("runId") long runId, @Param("start") int start, @Param("end") int end);

    Row findDoneByFingerprint(@Param("runId") long runId, @Param("start") int start, @Param("end") int end,
                              @Param("fingerprint") String fingerprint);

    Row findGenerating(@Param("runId") long runId);

    List<Row> listByRun(@Param("runId") long runId, @Param("limit") int limit);

    Integer maxVersion(@Param("runId") long runId, @Param("start") int start, @Param("end") int end);

    int finish(@Param("id") long id, @Param("report") String report);

    int failReview(@Param("id") long id, @Param("code") String code, @Param("reason") String reason);

    long countDirectorSettled(@Param("runId") long runId);

    CandidateContinuity continuityOf(@Param("candidateId") long candidateId);

    String cardJson(@Param("planId") long planId, @Param("ordinal") int ordinal);
}
