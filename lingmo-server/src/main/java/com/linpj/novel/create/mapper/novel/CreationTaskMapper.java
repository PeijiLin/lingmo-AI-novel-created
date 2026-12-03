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

    @Select(value = """
            UPDATE creation_task
            SET status='RUNNING', execution_generation=COALESCE(execution_generation, 0) + 1,
                heartbeat_at=CURRENT_TIMESTAMP,
                lease_until=CURRENT_TIMESTAMP + INTERVAL '2 minutes', updated_at=CURRENT_TIMESTAMP
            WHERE id=#{taskId} AND task_kind=#{kind} AND book_execution_key IS NOT NULL AND status='PENDING'
            RETURNING id AS task_id, book_id, book_plan_id AS plan_id, execution_generation AS generation,
                      CAST(params AS text) AS params
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    BookExecutionClaim claimBookExecution(@Param("taskId") long taskId, @Param("kind") String kind);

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
            UPDATE creation_task SET status='FAILED', error=#{reason}, lease_until=NULL, updated_at=CURRENT_TIMESTAMP
            WHERE id=#{taskId} AND task_kind=#{kind} AND status='RUNNING' AND execution_generation=#{generation}
            """)
    int failBookExecution(@Param("taskId") long taskId, @Param("kind") String kind,
                          @Param("generation") long generation, @Param("reason") String reason);
}
