package com.linpj.novel.create.module.creation.mapper;

import org.apache.ibatis.annotations.AutomapConstructor;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

@Mapper
public interface BookDirectorDecisionMapper {

    record NewDecision(long runId, int roundNo, long executionTaskId, String actionId, String action,
                       String targetChapterKey, Integer targetRangeStart, Integer targetRangeEnd,
                       Integer candidateRevision, String reason, String evidenceIds, String payload,
                       String inputFingerprint, long expectedBlackboardRevision, String status,
                       Long childTaskId, Long usageInputTokens, Long usageOutputTokens,
                       Long usageTotalTokens, String detail) {}

    record Row(long id, long runId, int roundNo, long executionTaskId, String actionId, String action,
               String targetChapterKey, Integer targetRangeStart, Integer targetRangeEnd,
               Integer candidateRevision, String reason, String evidenceIds, String payload,
               String inputFingerprint, long expectedBlackboardRevision, String status, Long childTaskId,
               Long usageInputTokens, Long usageOutputTokens, Long usageTotalTokens, String detail,
               Instant createdAt) {
        @AutomapConstructor
        public Row {}
    }

    record Usage(long input, long output, long total) {
        @AutomapConstructor
        public Usage {}
    }

    Long insert(@Param("decision") NewDecision decision);

    Row findByRound(@Param("runId") long runId, @Param("roundNo") int roundNo);

    Row findLatest(@Param("runId") long runId);

    int maxRound(@Param("runId") long runId);

    int countRoundsForTarget(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    List<Row> listByRun(@Param("runId") long runId, @Param("limit") int limit);

    Usage usageOfTask(@Param("taskId") long taskId);
}
