package com.linpj.novel.create.mapper.novel;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface BookCreationRecoveryMapper {
    record Task(long id, Long runId, String kind, long generation) {}
    record Run(long id, long version) {}

    @Select("""
            SELECT t.id, t.book_run_id AS run_id, t.task_kind AS kind, COALESCE(t.execution_generation, 0) AS generation
            FROM creation_task t
            LEFT JOIN creation_outbox o ON o.business_key='book-execution:' || t.id
            WHERE t.book_execution_key IS NOT NULL AND (t.status='PENDING'
                  OR (t.status='RUNNING' AND t.lease_until <= clock_timestamp()))
              AND (t.book_retry_at IS NULL OR t.book_retry_at <= clock_timestamp())
              AND (o.id IS NULL OR o.delivered_at <= clock_timestamp() - INTERVAL '10 seconds')
              AND ((t.task_kind='BOOK_PLANNING' AND EXISTS (
                  SELECT 1 FROM book_creation_plan p WHERE p.id=t.book_plan_id AND p.status='GENERATING'
              )) OR (t.task_kind='BOOK_CHAPTER' AND EXISTS (
                  SELECT 1 FROM book_creation_run r JOIN book_creation_run_item i ON i.run_id=r.id
                  WHERE r.id=t.book_run_id AND r.status IN ('RUNNING', 'PAUSING')
                    AND i.execution_task_id=t.id AND i.status='RUNNING'
              )) OR (t.task_kind='BOOK_EXTRACTION' AND
            """ + BookContinuityMapper.ELIGIBLE_EXTRACTION + """
              ))
            ORDER BY o.delivered_at NULLS FIRST, t.id LIMIT 50
            """)
    List<Task> claimable();

    @Select("""
            SELECT t.id, t.book_run_id AS run_id, t.task_kind AS kind, COALESCE(t.execution_generation, 0) AS generation
            FROM creation_task t JOIN book_creation_run r ON r.id=t.book_run_id AND r.status='CANCELLED'
            WHERE t.task_kind IN ('BOOK_CHAPTER', 'BOOK_EXTRACTION') AND (t.status='PENDING'
                  OR (t.status='RUNNING' AND t.lease_until <= clock_timestamp()))
            ORDER BY t.id LIMIT 50
            """)
    List<Task> cancelledExpired();

    @Update("""
            UPDATE creation_task t SET status='FAILED', error='整书任务已取消', lease_until=NULL, book_retry_at=NULL,
                book_failure_code=NULL,
                updated_at=clock_timestamp()
            WHERE t.id=#{id} AND t.task_kind IN ('BOOK_CHAPTER', 'BOOK_EXTRACTION')
              AND COALESCE(t.execution_generation, 0)=#{generation}
              AND (t.status='PENDING' OR (t.status='RUNNING' AND t.lease_until <= clock_timestamp()))
              AND EXISTS (SELECT 1 FROM book_creation_run r WHERE r.id=t.book_run_id AND r.status='CANCELLED')
            """)
    int abandonCancelled(@Param("id") long id, @Param("generation") long generation);

    @Select("""
            SELECT r.id, r.version FROM book_creation_run r
            LEFT JOIN creation_outbox o ON o.business_key='book-run:' || r.id || ':version:' || r.version
            WHERE (o.id IS NULL OR o.delivered_at <= clock_timestamp() - INTERVAL '10 seconds')
              AND ((r.status='QUEUED' AND (r.waiting_reason IS DISTINCT FROM 'CONTINUITY' OR NOT EXISTS (
                  SELECT 1 FROM book_creation_run_item i
                  LEFT JOIN book_creation_candidate ca ON ca.id=i.current_candidate_id
                  JOIN creation_task e ON e.id=ca.continuity_task_id AND e.book_run_id=r.id
                    AND e.task_kind='BOOK_EXTRACTION' AND e.status IN ('PENDING','RUNNING')
                  WHERE i.run_id=r.id AND i.status='READY'
                    AND ca.continuity->>'schemaVersion' IS DISTINCT FROM '1'
              ))) OR (r.status IN ('RUNNING', 'PAUSING', 'CANCELLED') AND EXISTS (
                  SELECT 1 FROM book_creation_run_item i
                  JOIN creation_task t ON t.id=i.execution_task_id AND t.book_run_id=r.id AND t.task_kind='BOOK_CHAPTER'
                  WHERE i.run_id=r.id AND i.status='RUNNING' AND t.status IN ('COMPLETED', 'FAILED')
              )))
            ORDER BY o.delivered_at NULLS FIRST, r.id LIMIT 50
            """)
    List<Run> stalledRuns();
}
