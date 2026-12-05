package com.linpj.novel.create.mapper.novel;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

@Mapper
public interface BookContinuityMapper {
    record Current(long id, long runId, long bookId, long planId, String chapterKey, int revision,
                   long snapshotId, String fingerprint, String content, Long extractionTaskId,
                   String extractionStatus, String extractionError, String failureCode, Instant retryAt, String report) {}

    Current chapter(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    Current execution(long taskId);

    List<Current> chapters(long runId);

    boolean retryable(long runId);

    int attach(@Param("id") long id, @Param("previous") Long previous, @Param("taskId") long taskId);

    int save(@Param("id") long id, @Param("taskId") long taskId, @Param("generation") long generation,
             @Param("state") String state, @Param("report") String report);
}
