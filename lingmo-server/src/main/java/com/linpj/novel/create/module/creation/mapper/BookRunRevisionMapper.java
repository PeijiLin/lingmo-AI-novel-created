package com.linpj.novel.create.module.creation.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.toolkit.SqlHelper;
import com.linpj.novel.create.module.creation.pojo.BookCreationRun;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.UUID;

/** 书籍运行修订号数据访问接口 */
@Mapper
public interface BookRunRevisionMapper {
    record Historical(long id, int revision, Long sourceCandidateId, String content, String review, long snapshotId,
                      String fingerprint, String continuityReport) {}
    record Rewrite(long candidateId, String text, String feedback) {}

    /** 历史 */
    Historical historical(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                          @Param("candidateId") long candidateId);

    /** 历史 */
    List<Historical> history(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    /** 重写 */
    Rewrite rewrite(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    /** 判断是否拥有LiveWork */
    boolean hasLiveWork(long runId);

    /** 判断是否拥有其他有效运行 */
    default boolean hasOtherActiveRun(long bookId, long runId) {
        var wrapper = new LambdaQueryWrapper<BookCreationRun>()
                .eq(BookCreationRun::getBookId, bookId)
                .ne(BookCreationRun::getId, runId)
                .in(BookCreationRun::getStatus, "QUEUED", "RUNNING", "WAITING_CONFIRMATION",
                        "PAUSING", "PAUSED", "NEEDS_ATTENTION");
        return SqlHelper.execute(BookCreationRun.class, m -> m.selectCount(wrapper)) > 0;
    }

    /** 取消Suffix */
    int cancelSuffix(@Param("runId") long runId, @Param("from") int from);

    /** 失效重写 */
    int invalidateRewrite(@Param("runId") long runId, @Param("from") int from, @Param("candidateId") long candidateId,
                          @Param("feedback") String feedback);

    /** L4：按影响证据只作废受影响章序（保守失效时仍用区间版本）。 */
    int cancelOrdinals(@Param("runId") long runId, @Param("ordinals") List<Integer> ordinals);

    /** 失效重写序号 */
    int invalidateRewriteOrdinals(@Param("runId") long runId, @Param("ordinals") List<Integer> ordinals,
                                  @Param("targetOrdinal") int targetOrdinal, @Param("candidateId") long candidateId,
                                  @Param("feedback") String feedback);

    /** 失效Sealed */
    default int invalidateSealed(long runId) {
        LambdaUpdateWrapper<BookCreationRunItem> wrapper = new LambdaUpdateWrapper<BookCreationRunItem>()
                .set(BookCreationRunItem::getStatus, "STALE")
                .set(BookCreationRunItem::getCurrentCandidateId, null)
                .set(BookCreationRunItem::getExecutionTaskId, null)
                .eq(BookCreationRunItem::getRunId, runId)
                .eq(BookCreationRunItem::getStatus, "READY");
        return SqlHelper.execute(BookCreationRunItem.class, m -> m.update(null, wrapper));
    }

    /** 关联Successor */
    default int linkSuccessor(long runId, long successor) {
        LambdaUpdateWrapper<BookCreationRun> wrapper = new LambdaUpdateWrapper<BookCreationRun>()
                .set(BookCreationRun::getSupersededByRunId, successor)
                .eq(BookCreationRun::getId, runId)
                .eq(BookCreationRun::getStatus, "CANCELLED")
                .eq(BookCreationRun::getCloseReason, "SUPERSEDED")
                .isNull(BookCreationRun::getSupersededByRunId);
        return SqlHelper.execute(BookCreationRun.class, m -> m.update(null, wrapper));
    }

    /** preserve尝试 */
    default int preserveTrial(long runId) {
        LambdaUpdateWrapper<BookCreationRun> wrapper = new LambdaUpdateWrapper<BookCreationRun>()
                .set(BookCreationRun::getTrialConfirmed, true)
                .eq(BookCreationRun::getId, runId)
                .eq(BookCreationRun::getStatus, "QUEUED");
        return SqlHelper.execute(BookCreationRun.class, m -> m.update(null, wrapper));
    }

    /** 复用任务 */
    Long reuseTask(@Param("runId") long runId, @Param("params") String params, @Param("key") String key);

    /** 复用结果 */
    int reuseResult(@Param("taskId") long taskId, @Param("sourceId") long sourceId);

    /** 复用候选 */
    Long reuseCandidate(@Param("runId") long runId, @Param("taskId") long taskId,
                        @Param("snapshotId") long snapshotId, @Param("sourceId") long sourceId);

    /** 选择Reused */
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

    /** 重开失败的 */
    int reopenFailed(@Param("runId") long runId, @Param("taskId") long taskId);

    /** 恢复执行失败的 */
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
