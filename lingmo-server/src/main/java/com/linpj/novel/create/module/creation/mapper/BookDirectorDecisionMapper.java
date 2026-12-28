package com.linpj.novel.create.module.creation.mapper;

import org.apache.ibatis.annotations.AutomapConstructor;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

/** 书籍导演决策数据访问接口 */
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

    /** 插入 */
    Long insert(@Param("decision") NewDecision decision);

    /** 按轮次查找 */
    Row findByRound(@Param("runId") long runId, @Param("roundNo") int roundNo);

    /** 查找最新 */
    Row findLatest(@Param("runId") long runId);

    /** 最大值轮次 */
    int maxRound(@Param("runId") long runId);

    /** 数量轮次目标 */
    int countRoundsForTarget(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    /** 按运行列出 */
    List<Row> listByRun(@Param("runId") long runId, @Param("limit") int limit);

    /** 使用量任务 */
    Usage usageOfTask(@Param("taskId") long taskId);
}
