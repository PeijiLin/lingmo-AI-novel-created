package com.linpj.novel.create.module.creation.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.toolkit.SqlHelper;
import com.linpj.novel.create.module.creation.pojo.BookCreationPlanChapter;
import com.linpj.novel.create.module.creation.pojo.BookCreationRun;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunCommand;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.AutomapConstructor;

import java.util.List;
import java.util.UUID;

/** 书籍创建运行数据访问接口 */
@Mapper
public interface BookCreationRunMapper {
    record Run(long id, long bookId, long planId, long planVersion, Long sourceRunId, String executionMode,
               String qualityMode, int startOrdinal, int endOrdinal, String baseline, String permissions,
               String status, long version, boolean trialEnabled, boolean trialConfirmed, String waitingReason,
               String closeReason, String commandFingerprint, Long successorRunId, long blackboardRevision) {
        @AutomapConstructor
        public Run {}

        public Run(long id, long bookId, long planId, long planVersion, Long sourceRunId, String executionMode,
                   String qualityMode, int startOrdinal, int endOrdinal, String baseline, String permissions,
                   String status, long version, boolean trialEnabled, boolean trialConfirmed, String waitingReason,
                   String closeReason, String commandFingerprint) {
            this(id, bookId, planId, planVersion, sourceRunId, executionMode, qualityMode, startOrdinal, endOrdinal, baseline,
                    permissions, status, version, trialEnabled, trialConfirmed, waitingReason, closeReason, commandFingerprint,
                    null, 1);
        }

        public Run(long id, long bookId, long planId, long planVersion, Long sourceRunId, String executionMode,
                   String qualityMode, int startOrdinal, int endOrdinal, String baseline, String permissions,
                   String status, long version, boolean trialEnabled, boolean trialConfirmed, String waitingReason,
                   String closeReason, String commandFingerprint, Long successorRunId) {
            this(id, bookId, planId, planVersion, sourceRunId, executionMode, qualityMode, startOrdinal, endOrdinal, baseline,
                    permissions, status, version, trialEnabled, trialConfirmed, waitingReason, closeReason, commandFingerprint,
                    successorRunId, 1);
        }
    }

    record Chapter(String chapterKey, int ordinal, String status, int attempt, Long taskId, String taskStatus,
                   String taskError, String currentStage, Long candidateId, Long snapshotId, String content,
                   boolean continuityReady, int targetWords) {
        /** 旧构造器兼容：活动字段上线前的测试/调用方。 */
        public Chapter(String chapterKey, int ordinal, String status, int attempt, Long taskId, String taskStatus,
                       String taskError, Long candidateId, Long snapshotId, String content,
                       boolean continuityReady, int targetWords) {
            this(chapterKey, ordinal, status, attempt, taskId, taskStatus, taskError, null,
                    candidateId, snapshotId, content, continuityReady, targetWords);
        }
    }

    record Candidate(long id, int revision, String content, String review, long snapshotId, String fingerprint) {}

    /** 当前候选审查 JSON 批量摘要行（避免按章 N+1 查询候选全文）。 */
    record CandidateReview(long candidateId, String review) {}

    /** 工作台整书运行批量摘要行（按作品聚合最新进行中或含未采用章节的运行）。 */
    record ActiveRunSummaryRow(long bookId, long runId, String status, String waitingReason,
                               int startOrdinal, int endOrdinal, int totalChapters,
                               int completedChapters, int adoptedChapters, int blockedChapters) {
        @AutomapConstructor
        public ActiveRunSummaryRow {}
    }

    record NewRun(long bookId, long planId, Long sourceRunId, String executionMode, String qualityMode,
                  int startOrdinal, int endOrdinal, String baseline, String permissions, boolean trialEnabled,
                  String idempotencyKey, String fingerprint) {}

    /** 查找 */
    Run find(@Param("bookId") long bookId, @Param("id") long id);

    /** 锁定 */
    Run lock(long id);

    /** 锁定自有 */
    Run lockOwned(@Param("bookId") long bookId, @Param("id") long id);

    /** 列出 */
    List<Run> list(@Param("bookId") long bookId, @Param("limit") int limit);

    /** 按键查找 */
    Run findByKey(@Param("bookId") long bookId, @Param("key") String key);

    /** 该作品仍会做快照/基线冻结校验的任务（未取消且仍有未采用章节）。用于章节草稿变更前置守卫。 */
    List<Run> frozenRuns(@Param("bookId") long bookId);

    /** 批量查询指定作品的进行中或含未采用章节的整书运行摘要。 */
    List<ActiveRunSummaryRow> summarizeActiveRunsByBookIds(@Param("bookIds") List<Long> bookIds);

    /** 判断是否拥有有效运行 */
    default boolean hasActiveRun(long bookId) {
        // Db.count(wrapper) 无法从无实体类的 LambdaQueryWrapper 推断实体（运行期抛错），走 SqlHelper 显式指定。
        var wrapper = new LambdaQueryWrapper<BookCreationRun>()
                .eq(BookCreationRun::getBookId, bookId)
                .in(BookCreationRun::getStatus, "QUEUED", "RUNNING", "WAITING_CONFIRMATION",
                        "PAUSING", "PAUSED", "NEEDS_ATTENTION");
        return SqlHelper.execute(BookCreationRun.class, m -> m.selectCount(wrapper)) > 0;
    }

    /** A2：该任务是否仍有在途导演执行（PENDING 或持有效租约的 RUNNING）。 */
    boolean hasLiveDirectorTask(@Param("runId") long runId);

    /** 扩展规划前置：存在进行中任务，或 READY/PAUSED 任务仍有未采用章节时阻塞。 */
    boolean hasExtensionBlockingRun(@Param("bookId") long bookId);

    /** 最后一项序号 */
    default Integer lastOrdinal(long planId) {
        QueryWrapper<BookCreationPlanChapter> wrapper = new QueryWrapper<BookCreationPlanChapter>()
                .select("MAX(ordinal)")
                .eq("plan_id", planId);
        List<Object> rows = SqlHelper.execute(BookCreationPlanChapter.class, m -> m.selectObjs(wrapper));
        if (rows == null || rows.isEmpty() || rows.get(0) == null) {
            return null;
        }
        return ((Number) rows.get(0)).intValue();
    }

    /** 插入 */
    Long insert(@Param("row") NewRun row);

    /** 插入章节 */
    int insertChapters(@Param("runId") long runId, @Param("planId") long planId, @Param("start") int start,
                       @Param("end") int end);

    /** 截断待处理范围 */
    int trimPendingRange(@Param("runId") long runId, @Param("end") int end);

    /** 章节 */
    List<Chapter> chapters(long runId);

    /** 候选 */
    Candidate candidate(@Param("runId") long runId, @Param("chapterKey") String chapterKey);

    /** 批量读取当前有效候选（READY/ADOPTED）的审查 JSON 摘要。 */
    List<CandidateReview> candidateReviews(@Param("runId") long runId);

    /** 流转 */
    int transition(@Param("id") long id, @Param("version") long version, @Param("status") String status,
                   @Param("reason") String reason, @Param("detail") String detail);

    /** 更新基线 */
    int updateBaseline(@Param("runId") long runId, @Param("baseline") String baseline);

    /** 确认尝试 */
    int confirmTrial(@Param("id") long id, @Param("version") long version, @Param("end") int end,
                     @Param("confirmed") boolean confirmed);

    /** 命令指纹 */
    default String commandFingerprint(long id, long version) {
        LambdaQueryWrapper<BookCreationRunCommand> wrapper = new LambdaQueryWrapper<BookCreationRunCommand>()
                .select(BookCreationRunCommand::getCommandFingerprint)
                .eq(BookCreationRunCommand::getRunId, id)
                .eq(BookCreationRunCommand::getExpectedVersion, version);
        BookCreationRunCommand row = SqlHelper.execute(BookCreationRunCommand.class, m -> m.selectOne(wrapper, false));
        return row == null ? null : row.getCommandFingerprint();
    }

    /** 记录命令 */
    default int recordCommand(long id, long version, String fingerprint) {
        BookCreationRunCommand row = new BookCreationRunCommand();
        row.setRunId(id);
        row.setExpectedVersion(version);
        row.setCommandFingerprint(fingerprint);
        return SqlHelper.execute(BookCreationRunCommand.class, m -> m.insert(row));
    }

    /** 标记运行中 */
    default int markRunning(long runId, String chapterKey, long taskId) {
        LambdaUpdateWrapper<BookCreationRunItem> wrapper = new LambdaUpdateWrapper<BookCreationRunItem>()
                .set(BookCreationRunItem::getStatus, "RUNNING")
                .eq(BookCreationRunItem::getRunId, runId)
                .eq(BookCreationRunItem::getChapterKey, UUID.fromString(chapterKey))
                .eq(BookCreationRunItem::getExecutionTaskId, taskId)
                .in(BookCreationRunItem::getStatus, "PENDING", "STALE");
        return SqlHelper.execute(BookCreationRunItem.class, m -> m.update(null, wrapper));
    }

    /** 选择候选 */
    default int selectCandidate(long runId, String chapterKey, long taskId, long candidateId) {
        LambdaUpdateWrapper<BookCreationRunItem> wrapper = new LambdaUpdateWrapper<BookCreationRunItem>()
                .set(BookCreationRunItem::getStatus, "READY")
                .set(BookCreationRunItem::getCurrentCandidateId, candidateId)
                .eq(BookCreationRunItem::getRunId, runId)
                .eq(BookCreationRunItem::getChapterKey, UUID.fromString(chapterKey))
                .eq(BookCreationRunItem::getExecutionTaskId, taskId)
                .eq(BookCreationRunItem::getStatus, "RUNNING");
        return SqlHelper.execute(BookCreationRunItem.class, m -> m.update(null, wrapper));
    }

    /** A3.2：候选替换（状态 RUNNING→READY 且换绑候选）发生时递增黑板版本；重复选择不递增 */
    int selectCandidateBump(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                            @Param("taskId") long taskId, @Param("candidateId") long candidateId);

    /** A3.2：黑板版本通用递增（状态结算、章卡细化、作者裁定等有效变化后调用） */
    int bumpBlackboard(@Param("runId") long runId);

    /** 标记章节Blocked */
    default int markChapterBlocked(long runId, String chapterKey, long taskId) {
        LambdaUpdateWrapper<BookCreationRunItem> wrapper = new LambdaUpdateWrapper<BookCreationRunItem>()
                .set(BookCreationRunItem::getStatus, "NEEDS_ATTENTION")
                .eq(BookCreationRunItem::getRunId, runId)
                .eq(BookCreationRunItem::getChapterKey, UUID.fromString(chapterKey))
                .eq(BookCreationRunItem::getExecutionTaskId, taskId)
                .eq(BookCreationRunItem::getStatus, "RUNNING");
        return SqlHelper.execute(BookCreationRunItem.class, m -> m.update(null, wrapper));
    }

    /** 重置尝试 */
    default int resetTrial(long runId, String chapterKey, long candidateId) {
        LambdaUpdateWrapper<BookCreationRunItem> wrapper = new LambdaUpdateWrapper<BookCreationRunItem>()
                .set(BookCreationRunItem::getStatus, "PENDING")
                .set(BookCreationRunItem::getCurrentCandidateId, null)
                .eq(BookCreationRunItem::getRunId, runId)
                .eq(BookCreationRunItem::getChapterKey, UUID.fromString(chapterKey))
                .eq(BookCreationRunItem::getCurrentCandidateId, candidateId)
                .eq(BookCreationRunItem::getStatus, "READY");
        return SqlHelper.execute(BookCreationRunItem.class, m -> m.update(null, wrapper));
    }

    /** 取消Undelivered */
    int cancelUndelivered(long runId);

    /** 取消Unready */
    int cancelUnready(long runId);

    /** 取消已结算章节 */
    default int cancelSettledChapter(long runId, String chapterKey) {
        LambdaUpdateWrapper<BookCreationRunItem> wrapper = new LambdaUpdateWrapper<BookCreationRunItem>()
                .set(BookCreationRunItem::getStatus, "CANCELLED")
                .eq(BookCreationRunItem::getRunId, runId)
                .eq(BookCreationRunItem::getChapterKey, UUID.fromString(chapterKey))
                .eq(BookCreationRunItem::getStatus, "RUNNING");
        return SqlHelper.execute(BookCreationRunItem.class, m -> m.update(null, wrapper));
    }
}
