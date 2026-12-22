package com.linpj.novel.create.module.creation.mapper;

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
                      String inputFingerprint, String intro, String options, boolean allowOther) {}

    record Row(long id, String requestId, long runId, Long decisionId, String originRole, Long executionTaskId,
               String nodeId, String variant, Integer attempt, Long snapshotId, Integer suspendedStepNo,
               Long candidateId, String chapterKey, String requestType, String question, String inputFingerprint,
               String status, long version, String replyType, String replyText, Long repliedBy, Instant repliedAt,
               Instant consumedAt, Instant createdAt,
               String intro, String options, boolean allowOther, String replyOptionId) {
        @AutomapConstructor
        public Row {}

        /** 旧构造器兼容：对话/选项字段上线前的测试与调用方。 */
        public Row(long id, String requestId, long runId, Long decisionId, String originRole, Long executionTaskId,
                   String nodeId, String variant, Integer attempt, Long snapshotId, Integer suspendedStepNo,
                   Long candidateId, String chapterKey, String requestType, String question, String inputFingerprint,
                   String status, long version, String replyType, String replyText, Long repliedBy, Instant repliedAt,
                   Instant consumedAt, Instant createdAt) {
            this(id, requestId, runId, decisionId, originRole, executionTaskId, nodeId, variant, attempt, snapshotId,
                    suspendedStepNo, candidateId, chapterKey, requestType, question, inputFingerprint, status, version,
                    replyType, replyText, repliedBy, repliedAt, consumedAt, createdAt, null, null, true, null);
        }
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
               @Param("replyText") String replyText, @Param("replyOptionId") String replyOptionId,
               @Param("repliedBy") Long repliedBy);

    int markConsumed(@Param("id") long id);

    int expire(@Param("runId") long runId);

    List<Row> listByRun(@Param("runId") long runId, @Param("limit") int limit);
}
