package com.linpj.novel.create.mapper.novel;

import org.apache.ibatis.annotations.AutomapConstructor;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

@Mapper
public interface AuthorRequestMapper {

    record NewRequest(long runId, Long decisionId, String originRole, Long executionTaskId, String nodeId,
                      String variant, Integer attempt, Long snapshotId, Integer suspendedStepNo, Long candidateId,
                      String chapterKey, String requestId, String requestType, String question,
                      String inputFingerprint) {}

    record Row(long id, String requestId, long runId, Long decisionId, String originRole, Long executionTaskId,
               String nodeId, String variant, Integer attempt, Long snapshotId, Integer suspendedStepNo,
               Long candidateId, String chapterKey, String requestType, String question, String inputFingerprint,
               String status, long version, String replyType, String replyText, Long repliedBy, Instant repliedAt,
               Instant consumedAt, Instant createdAt) {
        @AutomapConstructor
        public Row {}
    }

    Long insert(@Param("request") NewRequest request);

    Row findByRequestId(@Param("requestId") String requestId);

    Row findPending(@Param("runId") long runId);

    Row lockPending(@Param("bookId") long bookId, @Param("runId") long runId,
                    @Param("requestId") String requestId);

    Row findAnswerForStep(@Param("taskId") long taskId, @Param("nodeId") String nodeId,
                          @Param("stepNo") int stepNo);

    Row findAnswered(@Param("runId") long runId);

    Row findApprovedRewrite(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                            @Param("candidateId") long candidateId);

    int markConsumedByRun(@Param("runId") long runId);

    int markConsumedByTask(@Param("taskId") long taskId);

    int answer(@Param("id") long id, @Param("version") long version, @Param("replyType") String replyType,
               @Param("replyText") String replyText, @Param("repliedBy") Long repliedBy);

    int markConsumed(@Param("id") long id);

    int expire(@Param("runId") long runId);

    List<Row> listByRun(@Param("runId") long runId, @Param("limit") int limit);
}
