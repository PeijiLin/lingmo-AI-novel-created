package com.linpj.novel.create.module.creation.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.toolkit.SqlHelper;
import com.linpj.novel.create.module.creation.pojo.BookCreationContextSnapshot;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunItem;
import com.linpj.novel.create.module.creation.pojo.CreationTask;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline.DraftRef;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.UUID;

/** 书籍章节执行数据访问接口 */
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

    /** 锁定项目 */
    Item lockItem(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    /** 最新卡片 */
    Card latestCard(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    /** 卡片 */
    List<Card> cards(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    /** 插入Initial卡片 */
    void insertInitialCard(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                           @Param("card") String card);

    /** 插入卡片修订号 */
    int insertCardRevision(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                           @Param("revision") int revision, @Param("card") String card);

    /** 查找快照 */
    Snapshot findSnapshot(long id);

    /** 查找快照ID */
    default Long findSnapshotId(long runId, String chapterKey, String fingerprint) {
        LambdaQueryWrapper<BookCreationContextSnapshot> wrapper = new LambdaQueryWrapper<BookCreationContextSnapshot>()
                .select(BookCreationContextSnapshot::getId)
                .eq(BookCreationContextSnapshot::getRunId, runId)
                .eq(BookCreationContextSnapshot::getChapterKey, UUID.fromString(chapterKey))
                .eq(BookCreationContextSnapshot::getFingerprint, fingerprint);
        BookCreationContextSnapshot row = SqlHelper.execute(BookCreationContextSnapshot.class, m -> m.selectOne(wrapper, false));
        return row == null ? null : row.getId();
    }

    /** 插入快照 */
    long insertSnapshot(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                        @Param("revision") int revision, @Param("fingerprint") String fingerprint,
                        @Param("snapshot") String snapshot);

    /** prior候选 */
    List<Prior> priorCandidates(@Param("runId") long runId, @Param("from") int from,
                                @Param("through") int through);

    /** 已采纳草稿 */
    List<DraftRef> adoptedDrafts(@Param("runId") long runId, @Param("through") int through);

    /** 绑定尝试次数 */
    default int bindAttempt(long runId, String chapterKey, int previous, int attempt, long taskId) {
        LambdaUpdateWrapper<BookCreationRunItem> wrapper = new LambdaUpdateWrapper<BookCreationRunItem>()
                .set(BookCreationRunItem::getExecutionTaskId, taskId)
                .set(BookCreationRunItem::getAttempt, attempt)
                .eq(BookCreationRunItem::getRunId, runId)
                .eq(BookCreationRunItem::getChapterKey, UUID.fromString(chapterKey))
                .eq(BookCreationRunItem::getAttempt, previous);
        return SqlHelper.execute(BookCreationRunItem.class, m -> m.update(null, wrapper));
    }

    /** 章节参数 */
    String chapterParams(long id);

    /** unfinished */
    default boolean unfinished(long id) {
        var wrapper = new LambdaQueryWrapper<CreationTask>()
                .eq(CreationTask::getId, id)
                .eq(CreationTask::getTaskKind, CreationTaskKind.BOOK_CHAPTER)
                .in(CreationTask::getStatus, "PENDING", "RUNNING");
        return SqlHelper.execute(CreationTask.class, m -> m.selectCount(wrapper)) > 0;
    }

    /** 锁定租约 */
    Long lockLease(@Param("taskId") long taskId, @Param("generation") long generation,
                   @Param("runId") long runId, @Param("chapterKey") String chapterKey, @Param("attempt") int attempt,
                   @Param("snapshotId") long snapshotId, @Param("fingerprint") String fingerprint);

    /** 续租 */
    int renew(@Param("taskId") long taskId, @Param("generation") long generation);

    /** 记录阶段 */
    int recordStage(@Param("taskId") long taskId, @Param("stage") String stage, @Param("tokens") int tokens);

    /** 记录使用量 */
    int recordUsage(@Param("taskId") long taskId, @Param("degraded") boolean degraded, @Param("elapsed") long elapsed);

    /** 插入产物 */
    int insertArtifact(@Param("taskId") long taskId, @Param("generation") long generation,
                       @Param("fingerprint") String fingerprint, @Param("stage") String stage,
                       @Param("round") int round, @Param("artifact") String artifact, @Param("tokens") int tokens);

    /** 插入或更新检查点 */
    int upsertCheckpoint(@Param("taskId") long taskId, @Param("generation") long generation,
                         @Param("fingerprint") String fingerprint, @Param("node") String node,
                         @Param("inputHash") String inputHash, @Param("resumeInputHash") String resumeInputHash,
                         @Param("tokens") int tokens);

    /** 检查点 */
    Checkpoint checkpoint(@Param("taskId") long taskId, @Param("generation") long generation,
                          @Param("fingerprint") String fingerprint, @Param("stage") String stage, @Param("round") int round,
                          @Param("node") String node, @Param("inputHash") String inputHash);

    /** 已记录令牌 */
    default long recordedTokens(long taskId) {
        QueryWrapper<CreationTask> wrapper = new QueryWrapper<CreationTask>()
                .select("COALESCE(total_tokens, 0)")
                .eq("id", taskId);
        List<Object> rows = SqlHelper.execute(CreationTask.class, m -> m.selectObjs(wrapper));
        if (rows == null || rows.isEmpty() || rows.get(0) == null) {
            return 0;
        }
        return ((Number) rows.get(0)).longValue();
    }

    /** 插入候选 */
    int insertCandidate(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                        @Param("revision") int revision, @Param("taskId") long taskId,
                        @Param("snapshotId") long snapshotId, @Param("content") String content,
                        @Param("review") String review);
}