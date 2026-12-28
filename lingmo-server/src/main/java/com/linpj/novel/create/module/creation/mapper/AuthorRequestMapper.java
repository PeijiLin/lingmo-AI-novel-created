package com.linpj.novel.create.module.creation.mapper;

import org.apache.ibatis.annotations.AutomapConstructor;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

/** 作者请求数据访问接口 */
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

    /** 插入 */
    Long insert(@Param("request") NewRequest request);

    /** 按请求ID查找 */
    Row findByRequestId(@Param("requestId") String requestId);

    /** 查找待处理 */
    Row findPending(@Param("runId") long runId);

    /** 锁定待处理 */
    Row lockPending(@Param("bookId") long bookId, @Param("runId") long runId,
                    @Param("requestId") String requestId);

    /** 查找Answer步骤 */
    Row findAnswerForStep(@Param("taskId") long taskId, @Param("nodeId") String nodeId,
                          @Param("stepNo") int stepNo);

    /** 查找Answered */
    Row findAnswered(@Param("runId") long runId);

    /** 查找已批准重写 */
    Row findApprovedRewrite(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                            @Param("candidateId") long candidateId);

    /** 按运行标记已消费 */
    int markConsumedByRun(@Param("runId") long runId);

    /** 按任务标记已消费 */
    int markConsumedByTask(@Param("taskId") long taskId);

    /** answer */
    int answer(@Param("id") long id, @Param("version") long version, @Param("replyType") String replyType,
               @Param("replyText") String replyText, @Param("replyOptionId") String replyOptionId,
               @Param("repliedBy") Long repliedBy);

    /** 标记已消费 */
    int markConsumed(@Param("id") long id);

    /** 过期 */
    int expire(@Param("runId") long runId);

    /** 按运行列出 */
    List<Row> listByRun(@Param("runId") long runId, @Param("limit") int limit);
}
