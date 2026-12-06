package com.linpj.novel.create.mapper.novel;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linpj.novel.create.pojo.entity.CreationTask;
import com.linpj.novel.create.pojo.pipeline.BookExecutionClaim;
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

    long sumBookTokens(@Param("bookId") Long bookId);
    int completeWithResult(@Param("taskId") Long taskId, @Param("degraded") boolean degraded,
                           @Param("tokens") int tokens, @Param("elapsedMs") long elapsedMs,
                           @Param("payload") String payload);

    String selectChapterResult(@Param("taskId") Long taskId);

    Long allocateBookExecution(@Param("planId") long planId, @Param("runId") Long runId,
                               @Param("kind") String kind, @Param("mode") String mode,
                               @Param("executionKey") String executionKey, @Param("params") String params);

    // Transaction-wide namespace reserved for whole-book chapter admission.
    int lockBookChapterAdmission();

    Long lockBookChapterRun(@Param("taskId") long taskId);

    Long lockBookExtractionRun(@Param("taskId") long taskId);

    Long lockBookDirectorRun(@Param("taskId") long taskId);

    BookExecutionClaim claimBookExecution(@Param("taskId") long taskId, @Param("kind") String kind,
                                           @Param("maxChapters") int maxChapters);

    String bookExecutionParams(@Param("taskId") long taskId);

    int expireBookLease(@Param("taskId") long taskId, @Param("generation") long generation);

    int renewBookExecution(@Param("taskId") long taskId, @Param("kind") String kind,
                           @Param("generation") long generation);

    int completeBookExecution(@Param("taskId") long taskId, @Param("kind") String kind,
                              @Param("generation") long generation, @Param("resultType") String resultType,
                              @Param("payload") String payload);

    int failBookExecution(@Param("taskId") long taskId, @Param("kind") String kind,
                          @Param("generation") long generation, @Param("reason") String reason,
                          @Param("failureCode") String failureCode);

    int deferBookExecution(@Param("taskId") long taskId, @Param("kind") String kind,
                           @Param("generation") long generation, @Param("reason") String reason,
                           @Param("failureCode") String failureCode, @Param("retryAt") Instant retryAt);
}
