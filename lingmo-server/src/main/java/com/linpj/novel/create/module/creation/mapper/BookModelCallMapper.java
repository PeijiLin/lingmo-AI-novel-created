package com.linpj.novel.create.module.creation.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

@Mapper
public interface BookModelCallMapper {
    record Attempt(String failureCode, Instant retryAt) {}
    record Usage(long used, long reserved, long uncertain) {}
    record TaskWait(long taskId, String failureCode, String reason, Instant retryAt) {}

    Long lockExecution(@Param("bookId") long bookId, @Param("taskId") long taskId, @Param("generation") long generation);

    long chargedOrHeld(long bookId);

    Attempt latest(@Param("taskId") long taskId, @Param("node") String node);

    long failedOrInterruptedCalls(@Param("taskId") long taskId, @Param("node") String node);

    int reserve(@Param("callId") String callId, @Param("bookId") long bookId, @Param("taskId") long taskId,
                @Param("node") String node, @Param("generation") long generation, @Param("tokens") long tokens);

    int settle(@Param("callId") String callId, @Param("status") String status, @Param("input") Long input,
               @Param("output") Long output, @Param("total") Long total, @Param("failureCode") String failureCode,
               @Param("retryAt") Instant retryAt);

    int markOrphaned();

    Usage runUsage(long runId);

    List<TaskWait> runWaits(long runId);

    TaskWait planningWait(@Param("bookId") long bookId, @Param("planId") long planId);

    /** A5：本任务导演执行累计已结算 token（跨恢复累计）。 */
    long directorUsage(@Param("runId") long runId);

    /** L6：单执行任务已结算 token（重点章提档按章独立展示费用）。 */
    long usageByTask(@Param("taskId") long taskId);
}
