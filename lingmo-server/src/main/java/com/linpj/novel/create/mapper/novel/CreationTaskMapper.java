package com.linpj.novel.create.mapper.novel;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linpj.novel.create.pojo.entity.CreationTask;
import com.linpj.novel.create.pojo.pipeline.BookExecutionClaim;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Options;
import java.time.Instant;

/**
 * 创作任务 Mapper
 *
 * @author HL
 */
@Mapper
public interface CreationTaskMapper extends BaseMapper<CreationTask> {
    @Insert("""
            WITH completed AS (
                UPDATE creation_task
                SET status='COMPLETED', degraded=#{degraded}, total_tokens=#{tokens},
                    elapsed_ms=#{elapsedMs}, updated_at=CURRENT_TIMESTAMP
                WHERE id=#{taskId} AND status='RUNNING' AND task_kind='LEGACY_CHAPTER'
                RETURNING id
            )
            INSERT INTO creation_task_result(task_id, result_type, schema_version, payload)
            SELECT id, 'CHAPTER_DRAFT', 1, CAST(#{payload} AS jsonb) FROM completed
            """)
    int completeWithResult(@Param("taskId") Long taskId, @Param("degraded") boolean degraded,
                           @Param("tokens") int tokens, @Param("elapsedMs") long elapsedMs,
                           @Param("payload") String payload);

    @Select("""
            SELECT CAST(payload AS text) FROM creation_task_result
            WHERE task_id=#{taskId} AND result_type='CHAPTER_DRAFT' AND schema_version=1
            """)
    String selectChapterResult(@Param("taskId") Long taskId);

    @Select(value = """
            INSERT INTO creation_task AS task
                (book_id, mode, status, params, task_kind, book_plan_id, book_run_id, book_execution_key)
            SELECT p.book_id, #{mode}, 'PENDING', CAST(#{params} AS jsonb),
                   #{kind}, p.id, #{runId,jdbcType=BIGINT}, #{executionKey}
            FROM book_creation_plan p
            WHERE p.id=#{planId} AND (#{runId,jdbcType=BIGINT} IS NULL OR EXISTS (
                SELECT 1 FROM book_creation_run r WHERE r.id=#{runId,jdbcType=BIGINT} AND r.plan_id=p.id
            ))
            ON CONFLICT (book_execution_key) DO UPDATE SET book_execution_key=EXCLUDED.book_execution_key
            WHERE task.book_plan_id=EXCLUDED.book_plan_id AND task.book_run_id IS NOT DISTINCT FROM EXCLUDED.book_run_id
              AND task.task_kind=EXCLUDED.task_kind AND task.mode=EXCLUDED.mode AND task.params=EXCLUDED.params
            RETURNING id
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    Long allocateBookExecution(@Param("planId") long planId, @Param("runId") Long runId,
                               @Param("kind") String kind, @Param("mode") String mode,
                               @Param("executionKey") String executionKey, @Param("params") String params);

    // Transaction-wide namespace reserved for whole-book chapter admission.
    @Select("SELECT 1 FROM pg_advisory_xact_lock(1280134481, 6)")
    int lockBookChapterAdmission();

    @Select("""
            SELECT r.id FROM book_creation_run r JOIN creation_task t ON t.book_run_id=r.id
            WHERE t.id=#{taskId} AND t.task_kind='BOOK_CHAPTER' AND r.status IN ('RUNNING', 'PAUSING')
            FOR UPDATE OF r
            """)
    Long lockBookChapterRun(@Param("taskId") long taskId);

    @Select("""
            SELECT r.id FROM book_creation_run r JOIN creation_task t ON t.book_run_id=r.id
            WHERE t.id=#{taskId} AND t.task_kind='BOOK_EXTRACTION' AND r.status='QUEUED' AND r.waiting_reason='CONTINUITY'
            FOR UPDATE OF r
            """)
    Long lockBookExtractionRun(@Param("taskId") long taskId);

    @Select(value = """
            UPDATE creation_task t
            SET status='RUNNING', execution_generation=COALESCE(t.execution_generation, 0) + 1,
                book_retry_at=NULL, book_failure_code=NULL, error=NULL,
                heartbeat_at=clock_timestamp(),
                lease_until=clock_timestamp() + INTERVAL '120 seconds', updated_at=clock_timestamp()
            WHERE t.id=#{taskId} AND t.task_kind=#{kind} AND t.book_execution_key IS NOT NULL
              AND (t.status='PENDING' OR (t.status='RUNNING' AND t.lease_until <= clock_timestamp()))
              AND (t.book_retry_at IS NULL OR t.book_retry_at <= clock_timestamp())
              AND (t.task_kind <> 'BOOK_PLANNING' OR EXISTS (
                  SELECT 1 FROM book_creation_plan p WHERE p.id=t.book_plan_id AND p.status='GENERATING'
              ))
              AND (t.task_kind <> 'BOOK_CHAPTER' OR (
                  EXISTS (
                      SELECT 1 FROM book_creation_run r JOIN book_creation_run_item i ON i.run_id=r.id
                      WHERE r.id=t.book_run_id AND r.status IN ('RUNNING', 'PAUSING')
                        AND i.execution_task_id=t.id AND i.status='RUNNING'
                  )
                  AND NOT EXISTS (
                      SELECT 1 FROM creation_task live WHERE live.task_kind='BOOK_CHAPTER'
                        AND live.status='RUNNING' AND live.lease_until > statement_timestamp()
                        AND live.book_id=t.book_id
                  )
                  AND (SELECT COUNT(*) FROM creation_task live WHERE live.task_kind='BOOK_CHAPTER'
                        AND live.status='RUNNING' AND live.lease_until > statement_timestamp()) < #{maxChapters}
              ))
              AND (t.task_kind <> 'BOOK_EXTRACTION' OR
            """ + BookContinuityMapper.ELIGIBLE_EXTRACTION + """
              )
            RETURNING t.id AS task_id, t.book_id, t.book_plan_id AS plan_id, t.execution_generation AS generation,
                      CAST(t.params AS text) AS params, t.book_run_id AS run_id
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    BookExecutionClaim claimBookExecution(@Param("taskId") long taskId, @Param("kind") String kind,
                                           @Param("maxChapters") int maxChapters);

    @Update("""
            UPDATE creation_task SET heartbeat_at=clock_timestamp(), lease_until=clock_timestamp()+INTERVAL '120 seconds'
            WHERE id=#{taskId} AND task_kind=#{kind} AND status='RUNNING'
              AND execution_generation=#{generation} AND lease_until > clock_timestamp()
            """)
    int renewBookExecution(@Param("taskId") long taskId, @Param("kind") String kind,
                           @Param("generation") long generation);

    @Insert("""
            WITH completed AS (
                UPDATE creation_task SET status='COMPLETED', updated_at=CURRENT_TIMESTAMP, lease_until=NULL
                WHERE id=#{taskId} AND task_kind=#{kind} AND status='RUNNING'
                  AND execution_generation=#{generation} AND lease_until > clock_timestamp()
                RETURNING id
            )
            INSERT INTO creation_task_result (task_id, result_type, schema_version, payload)
            SELECT id, #{resultType}, 1, CAST(#{payload} AS jsonb) FROM completed
            """)
    int completeBookExecution(@Param("taskId") long taskId, @Param("kind") String kind,
                              @Param("generation") long generation, @Param("resultType") String resultType,
                              @Param("payload") String payload);

    @Update("""
            UPDATE creation_task SET status='FAILED', error=#{reason}, lease_until=NULL, book_retry_at=NULL,
                book_failure_code=#{failureCode,jdbcType=VARCHAR}, updated_at=CURRENT_TIMESTAMP
            WHERE id=#{taskId} AND task_kind=#{kind} AND status='RUNNING' AND execution_generation=#{generation}
              AND lease_until > clock_timestamp()
            """)
    int failBookExecution(@Param("taskId") long taskId, @Param("kind") String kind,
                          @Param("generation") long generation, @Param("reason") String reason,
                          @Param("failureCode") String failureCode);

    @Update("""
            UPDATE creation_task SET status='PENDING', error=#{reason}, lease_until=NULL,
                book_retry_at=#{retryAt}, book_failure_code=#{failureCode}, updated_at=clock_timestamp()
            WHERE id=#{taskId} AND task_kind=#{kind} AND status='RUNNING' AND execution_generation=#{generation}
              AND lease_until > clock_timestamp()
            """)
    int deferBookExecution(@Param("taskId") long taskId, @Param("kind") String kind,
                           @Param("generation") long generation, @Param("reason") String reason,
                           @Param("failureCode") String failureCode, @Param("retryAt") Instant retryAt);
}
