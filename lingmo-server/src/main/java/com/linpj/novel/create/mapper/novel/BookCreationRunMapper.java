package com.linpj.novel.create.mapper.novel;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.AutomapConstructor;

import java.util.List;

@Mapper
public interface BookCreationRunMapper {
    record Run(long id, long bookId, long planId, long planVersion, Long sourceRunId, String executionMode,
               String qualityMode, int startOrdinal, int endOrdinal, String baseline, String permissions,
               String status, long version, boolean trialEnabled, boolean trialConfirmed, String waitingReason,
               String closeReason, String commandFingerprint, Long successorRunId) {
        @AutomapConstructor
        public Run {}

        public Run(long id, long bookId, long planId, long planVersion, Long sourceRunId, String executionMode,
                   String qualityMode, int startOrdinal, int endOrdinal, String baseline, String permissions,
                   String status, long version, boolean trialEnabled, boolean trialConfirmed, String waitingReason,
                   String closeReason, String commandFingerprint) {
            this(id, bookId, planId, planVersion, sourceRunId, executionMode, qualityMode, startOrdinal, endOrdinal, baseline,
                    permissions, status, version, trialEnabled, trialConfirmed, waitingReason, closeReason, commandFingerprint, null);
        }
    }

    record Chapter(String chapterKey, int ordinal, String status, int attempt, Long taskId, String taskStatus,
                   String taskError, Long candidateId, Long snapshotId, String content, boolean continuityReady,
                   int targetWords) {}

    record Candidate(long id, int revision, String content, String review, long snapshotId, String fingerprint) {}

    record NewRun(long bookId, long planId, Long sourceRunId, String executionMode, String qualityMode,
                  int startOrdinal, int endOrdinal, String baseline, String permissions, boolean trialEnabled,
                  String idempotencyKey, String fingerprint) {}

    String RUN = """
            SELECT r.id, r.book_id, r.plan_id, p.version AS plan_version, r.source_run_id, r.execution_mode,
                   r.quality_mode, r.start_ordinal, r.end_ordinal, r.baseline::text AS baseline,
                   r.permissions::text AS permissions, r.status, r.version, r.trial_enabled, r.trial_confirmed,
                   r.waiting_reason, r.close_reason, r.command_fingerprint, r.superseded_by_run_id AS successor_run_id
            FROM book_creation_run r JOIN book_creation_plan p ON p.id=r.plan_id AND p.book_id=r.book_id
            """;

    @Select(RUN + " WHERE r.book_id=#{bookId} AND r.id=#{id}")
    Run find(@Param("bookId") long bookId, @Param("id") long id);

    @Select(RUN + " WHERE r.id=#{id} FOR UPDATE OF r")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    Run lock(long id);

    @Select(RUN + " WHERE r.book_id=#{bookId} AND r.id=#{id} FOR UPDATE OF r")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    Run lockOwned(@Param("bookId") long bookId, @Param("id") long id);

    @Select(RUN + " WHERE r.book_id=#{bookId} ORDER BY r.id DESC LIMIT #{limit}")
    List<Run> list(@Param("bookId") long bookId, @Param("limit") int limit);

    @Select(RUN + " WHERE r.book_id=#{bookId} AND r.idempotency_key=#{key}")
    Run findByKey(@Param("bookId") long bookId, @Param("key") String key);

    @Select("""
            SELECT EXISTS(SELECT 1 FROM book_creation_run WHERE book_id=#{bookId}
                AND status IN ('QUEUED', 'RUNNING', 'WAITING_CONFIRMATION', 'PAUSING', 'PAUSED', 'NEEDS_ATTENTION'))
            """)
    boolean hasActiveRun(long bookId);

    @Select("SELECT MAX(ordinal) FROM book_creation_plan_chapter WHERE plan_id=#{planId}")
    Integer lastOrdinal(long planId);

    @Select(value = """
            INSERT INTO book_creation_run(book_id, plan_id, source_run_id, execution_mode, quality_mode,
                start_ordinal, end_ordinal, baseline, permissions, status, trial_enabled,
                idempotency_key, command_fingerprint)
            VALUES(#{row.bookId}, #{row.planId}, #{row.sourceRunId,jdbcType=BIGINT}, #{row.executionMode},
                #{row.qualityMode}, #{row.startOrdinal}, #{row.endOrdinal}, CAST(#{row.baseline} AS jsonb),
                CAST(#{row.permissions} AS jsonb), 'QUEUED', #{row.trialEnabled}, #{row.idempotencyKey}, #{row.fingerprint})
            ON CONFLICT DO NOTHING RETURNING id
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    Long insert(@Param("row") NewRun row);

    @Insert("""
            INSERT INTO book_creation_run_item(run_id, plan_id, chapter_key, status)
            SELECT #{runId}, plan_id, chapter_key, 'PENDING' FROM book_creation_plan_chapter
            WHERE plan_id=#{planId} AND ordinal BETWEEN #{start} AND #{end}
            """)
    int insertChapters(@Param("runId") long runId, @Param("planId") long planId, @Param("start") int start,
                       @Param("end") int end);

    @Delete("""
            DELETE FROM book_creation_run_item i USING book_creation_plan_chapter c
            WHERE i.run_id=#{runId} AND i.plan_id=c.plan_id AND i.chapter_key=c.chapter_key
              AND c.ordinal > #{end} AND i.status='PENDING' AND i.attempt=0
            """)
    int trimPendingRange(@Param("runId") long runId, @Param("end") int end);

    @Select("""
            SELECT c.chapter_key::text AS chapter_key, c.ordinal, i.status, i.attempt,
                   t.id AS task_id, t.status AS task_status, t.error AS task_error,
                   ca.id AS candidate_id, ca.snapshot_id, ca.content,
                   COALESCE(ca.continuity->>'schemaVersion'='1', false) AS continuity_ready,
                   c.target_words
            FROM book_creation_run_item i
            JOIN book_creation_plan_chapter c ON c.plan_id=i.plan_id AND c.chapter_key=i.chapter_key
            LEFT JOIN creation_task t ON t.id=i.execution_task_id AND t.book_run_id=i.run_id
                AND t.book_plan_id=i.plan_id AND t.task_kind='BOOK_CHAPTER'
            LEFT JOIN book_creation_context_snapshot s ON s.run_id=i.run_id AND s.chapter_key=i.chapter_key
                AND s.id::text=t.params->>'snapshotId' AND s.fingerprint=t.params->>'fingerprint'
            LEFT JOIN book_creation_candidate ca ON ca.run_id=i.run_id AND ca.chapter_key=i.chapter_key
                AND ca.task_id=t.id AND ca.revision=i.attempt AND ca.snapshot_id=s.id AND t.status='COMPLETED'
                AND (i.status='RUNNING' OR ca.id=i.current_candidate_id)
                AND NOT EXISTS (SELECT 1 FROM book_creation_execution_card newer
                    WHERE newer.run_id=i.run_id AND newer.chapter_key=i.chapter_key AND newer.revision>s.card_revision)
            WHERE i.run_id=#{runId} ORDER BY c.ordinal
            """)
    List<Chapter> chapters(long runId);

    @Select("""
            SELECT ca.id, ca.revision, ca.content, ca.review::text AS review, ca.snapshot_id, s.fingerprint
            FROM book_creation_run_item i
            JOIN book_creation_candidate ca ON ca.id=i.current_candidate_id AND ca.run_id=i.run_id
                AND ca.chapter_key=i.chapter_key AND ca.task_id=i.execution_task_id AND ca.revision=i.attempt
            JOIN book_creation_context_snapshot s ON s.id=ca.snapshot_id AND s.run_id=i.run_id AND s.chapter_key=i.chapter_key
            JOIN creation_task t ON t.id=ca.task_id AND t.book_run_id=i.run_id
                AND t.task_kind='BOOK_CHAPTER' AND t.status='COMPLETED'
                AND t.params->>'snapshotId'=s.id::text AND t.params->>'fingerprint'=s.fingerprint
            WHERE i.run_id=#{runId} AND i.chapter_key=CAST(#{chapterKey} AS uuid) AND i.status='READY'
              AND NOT EXISTS (SELECT 1 FROM book_creation_execution_card newer
                  WHERE newer.run_id=i.run_id AND newer.chapter_key=i.chapter_key AND newer.revision>s.card_revision)
            """)
    Candidate candidate(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    @Update("""
            UPDATE book_creation_run SET status=#{status}, waiting_reason=#{reason,jdbcType=VARCHAR},
                close_reason=#{detail,jdbcType=VARCHAR}, version=version+1, updated_at=CURRENT_TIMESTAMP
            WHERE id=#{id} AND version=#{version}
            """)
    int transition(@Param("id") long id, @Param("version") long version, @Param("status") String status,
                   @Param("reason") String reason, @Param("detail") String detail);

    @Update("""
            UPDATE book_creation_run SET status='QUEUED', end_ordinal=#{end}, trial_confirmed=#{confirmed},
                waiting_reason=NULL, close_reason=NULL, version=version+1, updated_at=CURRENT_TIMESTAMP
            WHERE id=#{id} AND version=#{version} AND status='WAITING_CONFIRMATION' AND waiting_reason='TRIAL'
            """)
    int confirmTrial(@Param("id") long id, @Param("version") long version, @Param("end") int end,
                     @Param("confirmed") boolean confirmed);

    @Select("""
            SELECT command_fingerprint FROM book_creation_run_command WHERE run_id=#{id} AND expected_version=#{version}
            """)
    String commandFingerprint(@Param("id") long id, @Param("version") long version);

    @Insert("""
            INSERT INTO book_creation_run_command(run_id, expected_version, command_fingerprint)
            VALUES (#{id}, #{version}, #{fingerprint})
            """)
    int recordCommand(@Param("id") long id, @Param("version") long version, @Param("fingerprint") String fingerprint);

    @Update("""
            UPDATE book_creation_run_item SET status='RUNNING'
            WHERE run_id=#{runId} AND chapter_key=CAST(#{chapterKey} AS uuid)
              AND execution_task_id=#{taskId} AND status IN ('PENDING','STALE')
            """)
    int markRunning(@Param("runId") long runId, @Param("chapterKey") String chapterKey, @Param("taskId") long taskId);

    @Update("""
            UPDATE book_creation_run_item SET status='READY', current_candidate_id=#{candidateId}
            WHERE run_id=#{runId} AND chapter_key=CAST(#{chapterKey} AS uuid)
              AND execution_task_id=#{taskId} AND status='RUNNING'
            """)
    int selectCandidate(@Param("runId") long runId, @Param("chapterKey") String chapterKey, @Param("taskId") long taskId,
                        @Param("candidateId") long candidateId);

    @Update("""
            UPDATE book_creation_run_item SET status='NEEDS_ATTENTION'
            WHERE run_id=#{runId} AND chapter_key=CAST(#{chapterKey} AS uuid)
              AND execution_task_id=#{taskId} AND status='RUNNING'
            """)
    int markChapterBlocked(@Param("runId") long runId, @Param("chapterKey") String chapterKey, @Param("taskId") long taskId);

    @Update("""
            UPDATE book_creation_run_item SET status='PENDING', current_candidate_id=NULL
            WHERE run_id=#{runId} AND chapter_key=CAST(#{chapterKey} AS uuid)
              AND current_candidate_id=#{candidateId} AND status='READY'
            """)
    int resetTrial(@Param("runId") long runId, @Param("chapterKey") String chapterKey, @Param("candidateId") long candidateId);

    @Update("""
            UPDATE creation_task SET status='FAILED', error='整书任务已取消', updated_at=CURRENT_TIMESTAMP,
                book_retry_at=NULL, book_failure_code=NULL
            WHERE book_run_id=#{runId} AND task_kind IN ('BOOK_CHAPTER','BOOK_EXTRACTION') AND status='PENDING'
            """)
    int cancelUndelivered(long runId);

    @Update("""
            UPDATE book_creation_run_item i SET status='CANCELLED'
            WHERE i.run_id=#{runId} AND (i.status IN ('PENDING', 'NEEDS_ATTENTION')
                OR (i.status='RUNNING' AND NOT EXISTS (
                    SELECT 1 FROM creation_task t WHERE t.id=i.execution_task_id AND t.book_run_id=i.run_id
                       AND t.task_kind='BOOK_CHAPTER' AND t.status IN ('RUNNING', 'COMPLETED')
                )))
            """)
    int cancelUnready(long runId);

    @Update("""
            UPDATE book_creation_run_item SET status='CANCELLED'
            WHERE run_id=#{runId} AND chapter_key=CAST(#{chapterKey} AS uuid) AND status='RUNNING'
            """)
    int cancelSettledChapter(@Param("runId") long runId, @Param("chapterKey") String chapterKey);
}
