package com.linpj.novel.create.module.creation.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.toolkit.SqlHelper;
import com.linpj.novel.create.module.creation.entity.BookCreationRun;
import com.linpj.novel.create.module.creation.entity.BookCreationRunItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.UUID;

@Mapper
public interface BookRunRevisionMapper {
    record Historical(long id, int revision, Long sourceCandidateId, String content, String review, long snapshotId,
                      String fingerprint, String continuityReport) {}
    record Rewrite(long candidateId, String text, String feedback) {}

    Historical historical(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                          @Param("candidateId") long candidateId);

    List<Historical> history(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    Rewrite rewrite(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    boolean hasLiveWork(long runId);

    default boolean hasOtherActiveRun(long bookId, long runId) {
        var wrapper = new LambdaQueryWrapper<BookCreationRun>()
                .eq(BookCreationRun::getBookId, bookId)
                .ne(BookCreationRun::getId, runId)
                .in(BookCreationRun::getStatus, "QUEUED", "RUNNING", "WAITING_CONFIRMATION",
                        "PAUSING", "PAUSED", "NEEDS_ATTENTION");
        return SqlHelper.execute(BookCreationRun.class, m -> m.selectCount(wrapper)) > 0;
    }

    int cancelSuffix(@Param("runId") long runId, @Param("from") int from);

    int invalidateRewrite(@Param("runId") long runId, @Param("from") int from, @Param("candidateId") long candidateId,
                          @Param("feedback") String feedback);

    /** L4：按影响证据只作废受影响章序（保守失效时仍用区间版本）。 */
    int cancelOrdinals(@Param("runId") long runId, @Param("ordinals") List<Integer> ordinals);

    int invalidateRewriteOrdinals(@Param("runId") long runId, @Param("ordinals") List<Integer> ordinals,
                                  @Param("targetOrdinal") int targetOrdinal, @Param("candidateId") long candidateId,
                                  @Param("feedback") String feedback);

    default int invalidateSealed(long runId) {
        LambdaUpdateWrapper<BookCreationRunItem> wrapper = new LambdaUpdateWrapper<BookCreationRunItem>()
                .set(BookCreationRunItem::getStatus, "STALE")
                .set(BookCreationRunItem::getCurrentCandidateId, null)
                .set(BookCreationRunItem::getExecutionTaskId, null)
                .eq(BookCreationRunItem::getRunId, runId)
                .eq(BookCreationRunItem::getStatus, "READY");
        return SqlHelper.execute(BookCreationRunItem.class, m -> m.update(null, wrapper));
    }

    default int linkSuccessor(long runId, long successor) {
        LambdaUpdateWrapper<BookCreationRun> wrapper = new LambdaUpdateWrapper<BookCreationRun>()
                .set(BookCreationRun::getSupersededByRunId, successor)
                .eq(BookCreationRun::getId, runId)
                .eq(BookCreationRun::getStatus, "CANCELLED")
                .eq(BookCreationRun::getCloseReason, "SUPERSEDED")
                .isNull(BookCreationRun::getSupersededByRunId);
        return SqlHelper.execute(BookCreationRun.class, m -> m.update(null, wrapper));
    }

    default int preserveTrial(long runId) {
        LambdaUpdateWrapper<BookCreationRun> wrapper = new LambdaUpdateWrapper<BookCreationRun>()
                .set(BookCreationRun::getTrialConfirmed, true)
                .eq(BookCreationRun::getId, runId)
                .eq(BookCreationRun::getStatus, "QUEUED");
        return SqlHelper.execute(BookCreationRun.class, m -> m.update(null, wrapper));
    }

    Long reuseTask(@Param("runId") long runId, @Param("params") String params, @Param("key") String key);

    int reuseResult(@Param("taskId") long taskId, @Param("sourceId") long sourceId);

    Long reuseCandidate(@Param("runId") long runId, @Param("taskId") long taskId,
                        @Param("snapshotId") long snapshotId, @Param("sourceId") long sourceId);

    default int selectReused(long runId, String chapterKey, long taskId, long candidateId) {
        LambdaUpdateWrapper<BookCreationRunItem> wrapper = new LambdaUpdateWrapper<BookCreationRunItem>()
                .set(BookCreationRunItem::getStatus, "READY")
                .set(BookCreationRunItem::getAttempt, 1)
                .set(BookCreationRunItem::getExecutionTaskId, taskId)
                .set(BookCreationRunItem::getCurrentCandidateId, candidateId)
                .eq(BookCreationRunItem::getRunId, runId)
                .eq(BookCreationRunItem::getChapterKey, UUID.fromString(chapterKey))
                .eq(BookCreationRunItem::getStatus, "PENDING")
                .eq(BookCreationRunItem::getAttempt, 0)
                .isNull(BookCreationRunItem::getExecutionTaskId);
        return SqlHelper.execute(BookCreationRunItem.class, m -> m.update(null, wrapper));
    }

    int reopenFailed(@Param("runId") long runId, @Param("taskId") long taskId);

    default int resumeFailed(long runId, String chapterKey, long taskId) {
        LambdaUpdateWrapper<BookCreationRunItem> wrapper = new LambdaUpdateWrapper<BookCreationRunItem>()
                .set(BookCreationRunItem::getStatus, "RUNNING")
                .eq(BookCreationRunItem::getRunId, runId)
                .eq(BookCreationRunItem::getChapterKey, UUID.fromString(chapterKey))
                .eq(BookCreationRunItem::getExecutionTaskId, taskId)
                .eq(BookCreationRunItem::getStatus, "NEEDS_ATTENTION")
                .isNull(BookCreationRunItem::getCurrentCandidateId);
        return SqlHelper.execute(BookCreationRunItem.class, m -> m.update(null, wrapper));
    }
}
