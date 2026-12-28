package com.linpj.novel.create.module.creation.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linpj.novel.create.module.creation.pojo.CreationTask;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.time.Instant;

/**
 * 创作任务 Mapper
 *
 * @author HL
 */
@Mapper
public interface CreationTaskMapper extends BaseMapper<CreationTask> {

    /** sum书籍令牌 */
    long sumBookTokens(@Param("bookId") Long bookId);
    /** 完成结果 */
    int completeWithResult(@Param("taskId") Long taskId, @Param("degraded") boolean degraded,
                           @Param("tokens") int tokens, @Param("elapsedMs") long elapsedMs,
                           @Param("payload") String payload);

    /** 选择章节结果 */
    String selectChapterResult(@Param("taskId") Long taskId);

    /** allocate书籍执行 */
    Long allocateBookExecution(@Param("planId") long planId, @Param("runId") Long runId,
                               @Param("kind") String kind, @Param("mode") String mode,
                               @Param("executionKey") String executionKey, @Param("params") String params);

    /** 书级任务（设定集）：book_plan_id 可空，直接落参数。 */
    Long allocateBookTask(@Param("bookId") long bookId, @Param("kind") String kind, @Param("mode") String mode,
                          @Param("executionKey") String executionKey, @Param("params") String params);

    /** A7 复跑：按执行键复用既有任务（PENDING / 租约过期的 RUNNING），避免重复派发冲突 */
    Long findBookExecutionByKey(@Param("executionKey") String executionKey, @Param("kind") String kind);

    /** A7 复跑：把租约过期的 RUNNING 任务重置为 PENDING 以便重新投递 */
    int requeueBookExecution(@Param("taskId") long taskId);

    // Transaction-wide namespace reserved for whole-book chapter admission.
    int lockBookChapterAdmission();

    /** 锁定书籍章节运行 */
    Long lockBookChapterRun(@Param("taskId") long taskId);

    /** 锁定书籍提取运行 */
    Long lockBookExtractionRun(@Param("taskId") long taskId);

    /** 锁定书籍导演运行 */
    Long lockBookDirectorRun(@Param("taskId") long taskId);

    /** 声明书籍执行 */
    BookExecutionClaim claimBookExecution(@Param("taskId") long taskId, @Param("kind") String kind,
                                           @Param("maxChapters") int maxChapters);

    /** 书籍执行参数 */
    String bookExecutionParams(@Param("taskId") long taskId);

    /** 过期书籍租约 */
    int expireBookLease(@Param("taskId") long taskId, @Param("generation") long generation);

    /** 续租书籍执行 */
    int renewBookExecution(@Param("taskId") long taskId, @Param("kind") String kind,
                           @Param("generation") long generation);

    /** 完成书籍执行 */
    int completeBookExecution(@Param("taskId") long taskId, @Param("kind") String kind,
                              @Param("generation") long generation, @Param("resultType") String resultType,
                              @Param("payload") String payload);

    /** 失败书籍执行 */
    int failBookExecution(@Param("taskId") long taskId, @Param("kind") String kind,
                          @Param("generation") long generation, @Param("reason") String reason,
                          @Param("failureCode") String failureCode);

    /** defer书籍执行 */
    int deferBookExecution(@Param("taskId") long taskId, @Param("kind") String kind,
                           @Param("generation") long generation, @Param("reason") String reason,
                           @Param("failureCode") String failureCode, @Param("retryAt") Instant retryAt);
}
