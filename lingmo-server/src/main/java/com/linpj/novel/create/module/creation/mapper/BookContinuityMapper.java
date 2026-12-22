package com.linpj.novel.create.module.creation.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

@Mapper
public interface BookContinuityMapper {
    record Current(long id, long runId, long bookId, long planId, String chapterKey, int revision,
                   long snapshotId, String fingerprint, String content, Long extractionTaskId,
                   String extractionStatus, String extractionError, String failureCode, Instant retryAt, String report,
                   String state) {

        /** 旧构造器兼容：无连续性 State。 */
        public Current(long id, long runId, long bookId, long planId, String chapterKey, int revision,
                       long snapshotId, String fingerprint, String content, Long extractionTaskId,
                       String extractionStatus, String extractionError, String failureCode, Instant retryAt, String report) {
            this(id, runId, bookId, planId, chapterKey, revision, snapshotId, fingerprint, content,
                    extractionTaskId, extractionStatus, extractionError, failureCode, retryAt, report, null);
        }
    }

    Current chapter(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    Current execution(long taskId);

    List<Current> chapters(long runId);

    boolean retryable(long runId);

    int attach(@Param("id") long id, @Param("previous") Long previous, @Param("taskId") long taskId);

    int save(@Param("id") long id, @Param("taskId") long taskId, @Param("generation") long generation,
             @Param("state") String state, @Param("report") String report);

    /** 语义误报裁定：回写带裁定标记的连续性报告（仅对已提取的候选）。 */
    int updateReport(@Param("id") long id, @Param("report") String report);

    /** 裁定后报告通过时落库连续性 State。 */
    int updateState(@Param("id") long id, @Param("state") String state);
}
