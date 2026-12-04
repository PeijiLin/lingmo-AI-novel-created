package com.linpj.novel.create.mapper.novel;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface BookContinuityMapper {
    record Current(long id, long runId, long bookId, long planId, String chapterKey, int revision,
                   long snapshotId, String fingerprint, String content, Long extractionTaskId,
                   String extractionStatus, String extractionError, String failureCode, Instant retryAt, String report) {}

    String ELIGIBLE_EXTRACTION = """
            EXISTS (
                SELECT 1
                FROM book_creation_run r JOIN book_creation_run_item i ON i.run_id=r.id
                JOIN book_creation_candidate ca ON ca.id=i.current_candidate_id AND ca.run_id=i.run_id
                    AND ca.chapter_key=i.chapter_key AND ca.task_id=i.execution_task_id AND ca.revision=i.attempt
                WHERE r.id=t.book_run_id AND r.status='QUEUED' AND r.waiting_reason='CONTINUITY'
                  AND i.status='READY' AND ca.continuity_task_id=t.id AND ca.id::text=t.params->>'candidateId'
            )
            """;

    String CURRENT = """
            SELECT ca.id, ca.run_id, r.book_id, r.plan_id, ca.chapter_key::text AS chapter_key, ca.revision,
                   ca.snapshot_id, s.fingerprint, ca.content, e.id AS extraction_task_id,
                   e.status AS extraction_status, e.error AS extraction_error, e.book_failure_code AS failure_code,
                   e.book_retry_at AS retry_at, ca.continuity_report::text AS report
            FROM book_creation_candidate ca
            JOIN book_creation_run_item i ON i.current_candidate_id=ca.id AND i.run_id=ca.run_id
                AND i.chapter_key=ca.chapter_key AND i.execution_task_id=ca.task_id AND i.attempt=ca.revision
            JOIN book_creation_run r ON r.id=i.run_id AND r.plan_id=i.plan_id
            JOIN book_creation_context_snapshot s ON s.id=ca.snapshot_id AND s.run_id=r.id
                AND s.chapter_key=i.chapter_key
            JOIN creation_task c ON c.id=ca.task_id AND c.book_run_id=r.id AND c.book_plan_id=r.plan_id
                AND c.task_kind='BOOK_CHAPTER' AND c.status='COMPLETED'
                AND c.params->>'snapshotId'=s.id::text AND c.params->>'fingerprint'=s.fingerprint
            LEFT JOIN creation_task e ON e.id=ca.continuity_task_id AND e.book_run_id=r.id AND e.book_plan_id=r.plan_id
                AND e.task_kind='BOOK_EXTRACTION' AND e.params->>'candidateId'=ca.id::text
            WHERE i.status='READY' AND NOT EXISTS (
                SELECT 1 FROM book_creation_execution_card newer
                WHERE newer.run_id=r.id AND newer.chapter_key=i.chapter_key AND newer.revision>s.card_revision
            )
            """;

    @Select(CURRENT + " AND r.id=#{runId} AND i.chapter_key=CAST(#{chapterKey} AS uuid)")
    Current chapter(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    @Select(CURRENT + " AND e.id=#{taskId}")
    Current execution(long taskId);

    @Select(CURRENT + " AND r.id=#{runId}")
    List<Current> chapters(long runId);

    @Select("SELECT EXISTS (" + CURRENT + " AND r.id=#{runId} AND e.status='FAILED')")
    boolean retryable(long runId);

    @Update("""
            UPDATE book_creation_candidate
            SET continuity_task_id=#{taskId}, continuity=NULL, continuity_report=NULL
            WHERE id=#{id} AND continuity_task_id IS NOT DISTINCT FROM #{previous,jdbcType=BIGINT}
            """)
    int attach(@Param("id") long id, @Param("previous") Long previous, @Param("taskId") long taskId);

    @Update("""
            UPDATE book_creation_candidate ca
            SET continuity=CAST(#{state,jdbcType=VARCHAR} AS jsonb), continuity_report=CAST(#{report} AS jsonb)
            FROM creation_task t
            WHERE ca.id=#{id} AND ca.continuity_task_id=t.id AND t.id=#{taskId} AND t.book_run_id=ca.run_id
              AND t.task_kind='BOOK_EXTRACTION' AND t.status='RUNNING' AND t.execution_generation=#{generation}
              AND t.lease_until>clock_timestamp() AND EXISTS (
                  SELECT 1 FROM book_creation_run_item i WHERE i.run_id=ca.run_id AND i.chapter_key=ca.chapter_key
                    AND i.status='READY' AND i.current_candidate_id=ca.id AND i.execution_task_id=ca.task_id
                    AND i.attempt=ca.revision
              )
            """)
    int save(@Param("id") long id, @Param("taskId") long taskId, @Param("generation") long generation,
             @Param("state") String state, @Param("report") String report);
}
