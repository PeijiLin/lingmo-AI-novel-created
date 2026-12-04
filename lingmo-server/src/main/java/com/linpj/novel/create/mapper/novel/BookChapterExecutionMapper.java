package com.linpj.novel.create.mapper.novel;

import com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline.DraftRef;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface BookChapterExecutionMapper {
    record Item(long runId, long bookId, long planId, long planVersion, String chapterKey, int ordinal,
                int targetWords, int attempt, Long executionTaskId, Long placeholderId, Long placeholderRevision,
                String baseline, String continuation, String intent, String card) {}
    record Card(int revision, String card) {}
    record Snapshot(long id, long runId, String chapterKey, int cardRevision, String fingerprint, String snapshot) {}
    record Prior(long id, String chapterKey, int ordinal, int revision, long snapshotId, String content,
                 String continuity) {}
    record Checkpoint(String artifact, String checkedHash) {}

    @Select("""
            SELECT r.id AS run_id, r.book_id, p.id AS plan_id, p.version AS plan_version,
                   CAST(i.chapter_key AS text) AS chapter_key, c.ordinal, c.target_words, i.attempt,
                   i.execution_task_id, c.bound_draft_id AS placeholder_id,
                   c.bound_content_revision AS placeholder_revision, CAST(r.baseline AS text) AS baseline,
                   CAST(p.continuation AS text) AS continuation, CAST(p.intent AS text) AS intent,
                   CAST(c.card AS text) AS card
            FROM book_creation_run r
            JOIN book_creation_plan p ON p.id=r.plan_id AND p.book_id=r.book_id
            JOIN book_creation_run_item i ON i.run_id=r.id AND i.plan_id=p.id
            JOIN book_creation_plan_chapter c ON c.plan_id=p.id AND c.chapter_key=i.chapter_key
            WHERE r.id=#{runId} AND i.chapter_key=CAST(#{chapterKey} AS uuid)
              AND p.status='CONFIRMED' AND c.ordinal BETWEEN r.start_ordinal AND r.end_ordinal
            FOR UPDATE OF i
            """)
    Item lockItem(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    @Select("""
            SELECT revision, CAST(card AS text) AS card
            FROM book_creation_execution_card
            WHERE run_id=#{runId} AND chapter_key=CAST(#{chapterKey} AS uuid)
            ORDER BY revision DESC LIMIT 1
            """)
    Card latestCard(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    @Insert("""
            INSERT INTO book_creation_execution_card(run_id, chapter_key, revision, card)
            VALUES(#{runId}, CAST(#{chapterKey} AS uuid), 1, CAST(#{card} AS jsonb))
            """)
    void insertInitialCard(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                           @Param("card") String card);

    @Select("""
            SELECT id, run_id, CAST(chapter_key AS text) AS chapter_key, card_revision, fingerprint,
                   CAST(snapshot AS text) AS snapshot
            FROM book_creation_context_snapshot WHERE id=#{id}
            """)
    Snapshot findSnapshot(long id);

    @Select("""
            SELECT id FROM book_creation_context_snapshot
            WHERE run_id=#{runId} AND chapter_key=CAST(#{chapterKey} AS uuid) AND fingerprint=#{fingerprint}
            """)
    Long findSnapshotId(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                        @Param("fingerprint") String fingerprint);

    @Select(value = """
            INSERT INTO book_creation_context_snapshot(run_id, chapter_key, card_revision, fingerprint, snapshot)
            VALUES(#{runId}, CAST(#{chapterKey} AS uuid), #{revision}, #{fingerprint}, CAST(#{snapshot} AS jsonb))
            RETURNING id
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    long insertSnapshot(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                        @Param("revision") int revision, @Param("fingerprint") String fingerprint,
                        @Param("snapshot") String snapshot);

    @Select("""
            SELECT ca.id, CAST(c.chapter_key AS text) AS chapter_key, c.ordinal, ca.revision,
                   ca.snapshot_id, ca.content, CAST(ca.continuity AS text) AS continuity
            FROM book_creation_run_item i
            JOIN book_creation_plan_chapter c ON c.plan_id=i.plan_id AND c.chapter_key=i.chapter_key
            JOIN book_creation_candidate ca ON ca.id=i.current_candidate_id
                AND ca.run_id=i.run_id AND ca.chapter_key=i.chapter_key
                AND ca.task_id=i.execution_task_id AND ca.revision=i.attempt
            JOIN book_creation_context_snapshot s ON s.id=ca.snapshot_id AND s.run_id=ca.run_id
                AND s.chapter_key=ca.chapter_key
            JOIN creation_task t ON t.id=ca.task_id AND t.status='COMPLETED' AND t.task_kind='BOOK_CHAPTER'
            WHERE i.run_id=#{runId} AND i.status IN ('READY','ADOPTED') AND ca.continuity->>'schemaVersion'='1'
              AND c.ordinal BETWEEN #{from} AND #{through}
              AND NOT EXISTS (SELECT 1 FROM book_creation_execution_card newer
                  WHERE newer.run_id=i.run_id AND newer.chapter_key=i.chapter_key AND newer.revision>s.card_revision)
            ORDER BY c.ordinal
            """)
    List<Prior> priorCandidates(@Param("runId") long runId, @Param("from") int from,
                                @Param("through") int through);

    @Select("""
            SELECT COALESCE(settlement.chapter_id, -1) AS draft_id, c.ordinal,
                   COALESCE(settlement.content_revision, -1) AS content_revision
            FROM book_creation_run_item i
            JOIN book_creation_run r ON r.id=i.run_id AND r.plan_id=i.plan_id
            JOIN book_creation_plan_chapter c ON c.plan_id=i.plan_id AND c.chapter_key=i.chapter_key
            LEFT JOIN chapter_settlement settlement ON settlement.candidate_id=i.current_candidate_id
                AND settlement.book_id=r.book_id AND settlement.ordinal=c.ordinal
            WHERE i.run_id=#{runId} AND i.status='ADOPTED' AND c.ordinal<=#{through}
            ORDER BY c.ordinal
            """)
    List<DraftRef> adoptedDrafts(@Param("runId") long runId, @Param("through") int through);

    @Update("""
            UPDATE book_creation_run_item
            SET execution_task_id=#{taskId}, attempt=#{attempt}
            WHERE run_id=#{runId} AND chapter_key=CAST(#{chapterKey} AS uuid) AND attempt=#{previous}
            """)
    int bindAttempt(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                    @Param("previous") int previous, @Param("attempt") int attempt, @Param("taskId") long taskId);

    @Select("""
            SELECT CAST(params AS text) FROM creation_task
            WHERE id=#{id} AND task_kind='BOOK_CHAPTER'
            """)
    String chapterParams(long id);

    @Select("""
            SELECT EXISTS(SELECT 1 FROM creation_task WHERE id=#{id} AND task_kind='BOOK_CHAPTER'
                AND status IN ('PENDING', 'RUNNING'))
            """)
    boolean unfinished(long id);

    @Select("""
            SELECT t.id FROM creation_task t
            JOIN book_creation_run_item i ON i.execution_task_id=t.id AND i.run_id=t.book_run_id
              AND i.chapter_key=CAST(#{chapterKey} AS uuid) AND i.attempt=#{attempt}
            WHERE t.id=#{taskId} AND t.book_run_id=#{runId} AND t.task_kind='BOOK_CHAPTER' AND t.status='RUNNING'
              AND t.execution_generation=#{generation} AND t.lease_until > clock_timestamp()
              AND t.params->>'snapshotId'=CAST(#{snapshotId} AS text) AND t.params->>'fingerprint'=#{fingerprint}
            FOR UPDATE OF i, t
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    Long lockLease(@Param("taskId") long taskId, @Param("generation") long generation,
                   @Param("runId") long runId, @Param("chapterKey") String chapterKey, @Param("attempt") int attempt,
                   @Param("snapshotId") long snapshotId, @Param("fingerprint") String fingerprint);

    @Update("""
            UPDATE creation_task SET heartbeat_at=clock_timestamp(), lease_until=clock_timestamp()+INTERVAL '120 seconds'
            WHERE id=#{taskId} AND execution_generation=#{generation} AND lease_until > clock_timestamp()
            """)
    int renew(@Param("taskId") long taskId, @Param("generation") long generation);

    @Update("""
            UPDATE creation_task SET current_stage=#{stage}, updated_at=clock_timestamp(),
                total_tokens=LEAST(2147483647, CAST(COALESCE(total_tokens, 0) AS bigint)+#{tokens})
            WHERE id=#{taskId} AND lease_until > clock_timestamp()
            """)
    int recordStage(@Param("taskId") long taskId, @Param("stage") String stage, @Param("tokens") int tokens);

    @Update("""
            UPDATE creation_task SET degraded=#{degraded}, elapsed_ms=#{elapsed}
            WHERE id=#{taskId} AND lease_until > clock_timestamp()
            """)
    int recordUsage(@Param("taskId") long taskId, @Param("degraded") boolean degraded, @Param("elapsed") long elapsed);

    @Insert("""
            INSERT INTO creation_stage_artifact(task_id, stage, round, artifact, tokens, elapsed_ms,
                                                input_fingerprint, execution_generation)
            VALUES(#{taskId}, #{stage}, #{round}, CAST(#{artifact} AS jsonb), #{tokens}, 0,
                   #{fingerprint}, #{generation})
            """)
    int insertArtifact(@Param("taskId") long taskId, @Param("generation") long generation,
                       @Param("fingerprint") String fingerprint, @Param("stage") String stage,
                       @Param("round") int round, @Param("artifact") String artifact, @Param("tokens") int tokens);

    @Insert("""
            INSERT INTO novel_node_checkpoint(run_id, node_id, status, input_hash, tokens,
                                              input_fingerprint, execution_generation, resume_input_hash)
            VALUES(#{taskId}, #{node}, 'SUCCEEDED', #{inputHash}, #{tokens}, #{fingerprint}, #{generation},
                   #{resumeInputHash,jdbcType=VARCHAR})
            ON CONFLICT (run_id, node_id) DO UPDATE SET status=EXCLUDED.status, input_hash=EXCLUDED.input_hash,
                tokens=EXCLUDED.tokens, input_fingerprint=EXCLUDED.input_fingerprint,
                execution_generation=EXCLUDED.execution_generation, resume_input_hash=EXCLUDED.resume_input_hash
            """)
    int upsertCheckpoint(@Param("taskId") long taskId, @Param("generation") long generation,
                         @Param("fingerprint") String fingerprint, @Param("node") String node,
                         @Param("inputHash") String inputHash, @Param("resumeInputHash") String resumeInputHash,
                         @Param("tokens") int tokens);

    @Select("""
            SELECT a.artifact::text AS artifact, p.input_hash AS checked_hash
            FROM novel_node_checkpoint p
            JOIN creation_stage_artifact a ON a.task_id=p.run_id AND a.execution_generation=p.execution_generation
                AND a.input_fingerprint=p.input_fingerprint AND a.stage=#{stage} AND a.round=#{round}
            WHERE p.run_id=#{taskId} AND p.node_id=#{node} AND p.status='SUCCEEDED'
              AND p.input_fingerprint=#{fingerprint} AND p.execution_generation < #{generation}
              AND (p.resume_input_hash=#{inputHash} OR (p.resume_input_hash IS NULL AND
                  (p.node_id='WRITING:1' OR (a.stage='CRITIC' AND p.input_hash=#{inputHash}))))
            ORDER BY a.id DESC LIMIT 1
            """)
    Checkpoint checkpoint(@Param("taskId") long taskId, @Param("generation") long generation,
                          @Param("fingerprint") String fingerprint, @Param("stage") String stage, @Param("round") int round,
                          @Param("node") String node, @Param("inputHash") String inputHash);

    @Select("SELECT COALESCE(total_tokens, 0) FROM creation_task WHERE id=#{taskId}")
    long recordedTokens(@Param("taskId") long taskId);

    @Insert("""
            INSERT INTO book_creation_candidate(run_id, chapter_key, revision, task_id, snapshot_id, content, review,
                                                source_candidate_id)
            SELECT i.run_id,i.chapter_key,#{revision},#{taskId},#{snapshotId},#{content},CAST(#{review} AS jsonb),
                   i.rewrite_source_candidate_id
            FROM book_creation_run_item i WHERE i.run_id=#{runId} AND i.chapter_key=CAST(#{chapterKey} AS uuid)
              AND i.attempt=#{revision} AND i.execution_task_id=#{taskId}
            """)
    int insertCandidate(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                        @Param("revision") int revision, @Param("taskId") long taskId,
                        @Param("snapshotId") long snapshotId, @Param("content") String content,
                        @Param("review") String review);
}
