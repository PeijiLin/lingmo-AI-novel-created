package com.linpj.novel.create.mapper.novel;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface BookModelCallMapper {
    record Attempt(String failureCode, Instant retryAt) {}
    record Usage(long used, long reserved, long uncertain) {}
    record TaskWait(long taskId, String failureCode, String reason, Instant retryAt) {}

    @Select("""
            SELECT t.id FROM creation_task t
            WHERE t.id=#{taskId} AND t.book_id=#{bookId} AND t.task_kind <> 'LEGACY_CHAPTER'
              AND t.status='RUNNING' AND t.execution_generation=#{generation} AND t.lease_until > clock_timestamp()
            FOR UPDATE
            """)
    Long lockExecution(@Param("bookId") long bookId, @Param("taskId") long taskId, @Param("generation") long generation);

    @Select("""
            SELECT COALESCE(SUM(CASE WHEN task_kind='LEGACY_CHAPTER' THEN total_tokens
                                     ELSE book_pre_metering_tokens END),0)
              + (SELECT COALESCE(SUM(CASE WHEN status='USED' THEN COALESCE(total_tokens,input_tokens+output_tokens,0)
                                           ELSE reserved_tokens END),0)
                 FROM book_creation_model_call WHERE book_id=#{bookId} AND status IN ('USED','RESERVED','UNCERTAIN'))
            FROM creation_task WHERE book_id=#{bookId}
            """)
    long chargedOrHeld(long bookId);

    @Select("""
            SELECT m.failure_code, m.retry_at FROM book_creation_model_call m JOIN creation_task t ON t.id=m.task_id
            WHERE m.task_id=#{taskId} AND m.node_key=#{node}
              AND m.execution_generation>=COALESCE(t.book_manual_generation,1)
            ORDER BY m.created_at DESC, m.call_id DESC LIMIT 1
            """)
    Attempt latest(@Param("taskId") long taskId, @Param("node") String node);

    @Select("""
            SELECT COUNT(*) FROM book_creation_model_call m JOIN creation_task t ON t.id=m.task_id
            WHERE m.task_id=#{taskId} AND m.node_key=#{node} AND m.execution_generation>=COALESCE(t.book_manual_generation,1)
              AND (m.failure_code IN ('RATE_LIMIT','TIMEOUT','UPSTREAM')
                OR (m.status IN ('RESERVED','UNCERTAIN') AND m.settled_at IS NULL))
            """)
    long failedOrInterruptedCalls(@Param("taskId") long taskId, @Param("node") String node);

    @Insert("""
            INSERT INTO book_creation_model_call
                (call_id, book_id, task_id, node_key, execution_generation, reserved_tokens, status, created_at)
            VALUES(CAST(#{callId} AS uuid), #{bookId}, #{taskId}, #{node}, #{generation}, #{tokens}, 'RESERVED', clock_timestamp())
            """)
    int reserve(@Param("callId") String callId, @Param("bookId") long bookId, @Param("taskId") long taskId,
                @Param("node") String node, @Param("generation") long generation, @Param("tokens") long tokens);

    @Update("""
            UPDATE book_creation_model_call SET status=#{status}, input_tokens=#{input,jdbcType=BIGINT},
                output_tokens=#{output,jdbcType=BIGINT}, total_tokens=#{total,jdbcType=BIGINT},
                failure_code=#{failureCode,jdbcType=VARCHAR}, retry_at=#{retryAt,jdbcType=TIMESTAMP},
                settled_at=clock_timestamp()
            WHERE call_id=CAST(#{callId} AS uuid) AND status IN ('RESERVED','UNCERTAIN') AND settled_at IS NULL
            """)
    int settle(@Param("callId") String callId, @Param("status") String status, @Param("input") Long input,
               @Param("output") Long output, @Param("total") Long total, @Param("failureCode") String failureCode,
               @Param("retryAt") Instant retryAt);

    @Update("""
            UPDATE book_creation_model_call SET status='UNCERTAIN' WHERE call_id IN (
                SELECT m.call_id FROM book_creation_model_call m JOIN creation_task t ON t.id=m.task_id
                WHERE m.status='RESERVED' AND (t.status <> 'RUNNING' OR t.execution_generation <> m.execution_generation
                  OR t.lease_until <= clock_timestamp())
                ORDER BY m.created_at LIMIT 50 FOR UPDATE OF m SKIP LOCKED
            ) AND status='RESERVED'
            """)
    int markOrphaned();

    @Select("""
            SELECT COALESCE(SUM(COALESCE(m.total_tokens,m.input_tokens+m.output_tokens,0)) FILTER (WHERE m.status='USED'),0) +
                   COALESCE((SELECT SUM(book_pre_metering_tokens) FROM creation_task WHERE book_run_id=#{runId}),0) AS used,
                   COALESCE(SUM(m.reserved_tokens) FILTER (WHERE m.status='RESERVED'),0) AS reserved,
                   COALESCE(SUM(m.reserved_tokens) FILTER (WHERE m.status='UNCERTAIN'),0) AS uncertain
            FROM book_creation_model_call m JOIN creation_task t ON t.id=m.task_id
            WHERE t.book_run_id=#{runId}
            """)
    Usage runUsage(long runId);

    @Select("""
            SELECT id AS task_id, book_failure_code AS failure_code, error AS reason, book_retry_at AS retry_at
            FROM creation_task WHERE book_run_id=#{runId} AND book_failure_code IS NOT NULL
            """)
    List<TaskWait> runWaits(long runId);

    @Select("""
            SELECT id AS task_id, book_failure_code AS failure_code, error AS reason, book_retry_at AS retry_at
            FROM creation_task WHERE book_id=#{bookId} AND book_plan_id=#{planId}
              AND task_kind='BOOK_PLANNING' AND book_execution_key='book-plan:' || #{planId}
              AND book_failure_code IS NOT NULL
            """)
    TaskWait planningWait(@Param("bookId") long bookId, @Param("planId") long planId);
}
