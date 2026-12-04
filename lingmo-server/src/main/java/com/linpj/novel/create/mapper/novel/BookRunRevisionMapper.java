package com.linpj.novel.create.mapper.novel;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface BookRunRevisionMapper {
    record Historical(long id, int revision, Long sourceCandidateId, String content, String review, long snapshotId,
                      String fingerprint, String continuityReport) {}
    record Rewrite(long candidateId, String text, String feedback) {}

    String HISTORY = """
            SELECT ca.id, ca.revision, ca.source_candidate_id, ca.content, ca.review::text AS review,
                   ca.snapshot_id, s.fingerprint, ca.continuity_report::text AS continuity_report
            FROM book_creation_candidate ca JOIN book_creation_context_snapshot s ON s.id=ca.snapshot_id
                AND s.run_id=ca.run_id AND s.chapter_key=ca.chapter_key
            JOIN creation_task t ON t.id=ca.task_id AND t.book_run_id=ca.run_id
                AND t.task_kind='BOOK_CHAPTER' AND t.status='COMPLETED'
                AND t.params->>'snapshotId'=s.id::text AND t.params->>'fingerprint'=s.fingerprint
            WHERE ca.run_id=#{runId} AND ca.chapter_key=CAST(#{chapterKey} AS uuid)
            """;

    @Select(HISTORY + " AND ca.id=#{candidateId}")
    Historical historical(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                          @Param("candidateId") long candidateId);

    @Select(HISTORY + " ORDER BY ca.revision DESC")
    List<Historical> history(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    @Select("""
            SELECT ca.id AS candidate_id, ca.content AS text, i.rewrite_feedback AS feedback
            FROM book_creation_run_item i JOIN book_creation_candidate ca ON ca.id=i.rewrite_source_candidate_id
                AND ca.run_id=i.run_id AND ca.chapter_key=i.chapter_key
            WHERE i.run_id=#{runId} AND i.chapter_key=CAST(#{chapterKey} AS uuid)
            """)
    Rewrite rewrite(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    @Select("""
            SELECT EXISTS(SELECT 1 FROM creation_task WHERE book_run_id=#{runId}
              AND task_kind IN ('BOOK_CHAPTER','BOOK_EXTRACTION') AND status='RUNNING' AND lease_until>clock_timestamp())
            """)
    boolean hasLiveWork(long runId);

    @Select("""
            SELECT EXISTS(SELECT 1 FROM book_creation_run WHERE book_id=#{bookId} AND id<>#{runId}
              AND status IN ('QUEUED','RUNNING','WAITING_CONFIRMATION','PAUSING','PAUSED','NEEDS_ATTENTION'))
            """)
    boolean hasOtherActiveRun(@Param("bookId") long bookId, @Param("runId") long runId);

    @Update("""
            UPDATE creation_task t SET status='FAILED', error='该尝试已由新版本取代', lease_until=NULL,
                book_retry_at=NULL, book_failure_code=NULL, updated_at=clock_timestamp()
            WHERE t.book_run_id=#{runId} AND (t.status='PENDING' OR
                (t.status='RUNNING' AND t.lease_until<=clock_timestamp()))
              AND EXISTS (
                SELECT 1 FROM book_creation_run_item i
                JOIN book_creation_plan_chapter c ON c.plan_id=i.plan_id AND c.chapter_key=i.chapter_key
                LEFT JOIN book_creation_candidate ca ON ca.id=i.current_candidate_id AND ca.run_id=i.run_id
                WHERE i.run_id=t.book_run_id AND c.ordinal>=#{from} AND i.status<>'ADOPTED'
                  AND ((t.task_kind='BOOK_CHAPTER' AND t.id=i.execution_task_id)
                       OR (t.task_kind='BOOK_EXTRACTION' AND t.id=ca.continuity_task_id))
              )
            """)
    int cancelSuffix(@Param("runId") long runId, @Param("from") int from);

    @Update("""
            UPDATE book_creation_run_item i
            SET status=CASE WHEN i.current_candidate_id IS NULL AND i.status<>'STALE' THEN 'PENDING' ELSE 'STALE' END,
                current_candidate_id=NULL, execution_task_id=NULL,
                rewrite_source_candidate_id=CASE WHEN c.ordinal=#{from} THEN #{candidateId} ELSE NULL END,
                rewrite_feedback=CASE WHEN c.ordinal=#{from} THEN #{feedback} ELSE NULL END
            FROM book_creation_plan_chapter c
            WHERE i.run_id=#{runId} AND i.plan_id=c.plan_id AND i.chapter_key=c.chapter_key
              AND c.ordinal>=#{from} AND i.status<>'ADOPTED'
            """)
    int invalidateRewrite(@Param("runId") long runId, @Param("from") int from, @Param("candidateId") long candidateId,
                          @Param("feedback") String feedback);

    @Update("""
            UPDATE book_creation_run_item SET status='STALE', current_candidate_id=NULL, execution_task_id=NULL
            WHERE run_id=#{runId} AND status='READY'
            """)
    int invalidateSealed(long runId);

    @Update("""
            UPDATE book_creation_run SET superseded_by_run_id=#{successor}
            WHERE id=#{runId} AND status='CANCELLED' AND close_reason='SUPERSEDED' AND superseded_by_run_id IS NULL
            """)
    int linkSuccessor(@Param("runId") long runId, @Param("successor") long successor);

    @Update("""
            UPDATE book_creation_run SET trial_confirmed=TRUE WHERE id=#{runId} AND status='QUEUED'
            """)
    int preserveTrial(long runId);

    @Select(value = """
            INSERT INTO creation_task(book_id, mode, status, params, task_kind, book_plan_id, book_run_id, book_execution_key,
                                      total_tokens, elapsed_ms)
            SELECT r.book_id,r.quality_mode,'COMPLETED',CAST(#{params} AS jsonb),'BOOK_CHAPTER',r.plan_id,r.id,
                   #{key},0,0
            FROM book_creation_run r WHERE r.id=#{runId} AND r.status='QUEUED'
            RETURNING id
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    Long reuseTask(@Param("runId") long runId, @Param("params") String params, @Param("key") String key);

    @Insert("""
            INSERT INTO creation_task_result(task_id,result_type,schema_version,payload)
            SELECT #{taskId},result.result_type,result.schema_version,result.payload
            FROM book_creation_candidate ca JOIN creation_task_result result ON result.task_id=ca.task_id
            WHERE ca.id=#{sourceId} AND result.result_type='CHAPTER_DRAFT' AND result.schema_version=1
            """)
    int reuseResult(@Param("taskId") long taskId, @Param("sourceId") long sourceId);

    @Select(value = """
            INSERT INTO book_creation_candidate(run_id,chapter_key,revision,task_id,snapshot_id,source_candidate_id,
                                                content,review,continuity,continuity_report)
            SELECT #{runId},ca.chapter_key,1,#{taskId},#{snapshotId},ca.id,ca.content,ca.review,ca.continuity,ca.continuity_report
            FROM book_creation_candidate ca
            WHERE ca.id=#{sourceId} AND ca.continuity->>'schemaVersion'='1'
            RETURNING id
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    Long reuseCandidate(@Param("runId") long runId, @Param("taskId") long taskId,
                        @Param("snapshotId") long snapshotId, @Param("sourceId") long sourceId);

    @Update("""
            UPDATE book_creation_run_item SET status='READY', attempt=1, execution_task_id=#{taskId},
                current_candidate_id=#{candidateId}
            WHERE run_id=#{runId} AND chapter_key=CAST(#{chapterKey} AS uuid)
              AND status='PENDING' AND attempt=0 AND execution_task_id IS NULL
            """)
    int selectReused(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                     @Param("taskId") long taskId, @Param("candidateId") long candidateId);

    @Update("""
            UPDATE creation_task SET status='PENDING', error=NULL, book_failure_code=NULL, book_retry_at=NULL,
                lease_until=NULL, book_manual_generation=COALESCE(execution_generation,0)+1, updated_at=clock_timestamp()
            WHERE id=#{taskId} AND book_run_id=#{runId} AND task_kind='BOOK_CHAPTER' AND status='FAILED'
            """)
    int reopenFailed(@Param("runId") long runId, @Param("taskId") long taskId);

    @Update("""
            UPDATE book_creation_run_item SET status='RUNNING'
            WHERE run_id=#{runId} AND chapter_key=CAST(#{chapterKey} AS uuid)
              AND execution_task_id=#{taskId} AND status='NEEDS_ATTENTION' AND current_candidate_id IS NULL
            """)
    int resumeFailed(@Param("runId") long runId, @Param("chapterKey") String chapterKey, @Param("taskId") long taskId);
}
