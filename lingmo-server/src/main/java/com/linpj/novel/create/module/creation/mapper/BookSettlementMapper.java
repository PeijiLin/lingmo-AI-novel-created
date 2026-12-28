package com.linpj.novel.create.module.creation.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.toolkit.SqlHelper;
import com.linpj.novel.create.module.creation.pojo.ChapterSettlement;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

/**
 * M11 正式结算数据访问：chapter_settlement 阶段状态机 + book_creation_book_state 结算水位。
 *
 * 阶段状态：PENDING / DONE / FAILED / SUPERSEDED；核心 FAILED 携带 core_failure（终态，不自动重试），
 * RAG/Wiki FAILED 携带退避重试信息（补偿扫描按 attempts/retry_at 控制）。
 */
@Mapper
public interface BookSettlementMapper {

    record Settlement(long id, long bookId, long chapterId, long contentRevision, int ordinal,
                      String title, String coreStatus, String coreFailure,
                      String ragStatus, int ragAttempts, Instant ragRetryAt,
                      String wikiStatus, int wikiAttempts, Instant wikiRetryAt,
                      String contentSnapshot, String extraction) {}

    record BookState(long bookId, long baselineRevision, int settledThroughOrdinal, Integer rebuildFromOrdinal) {}

    /** 查找 */
    Settlement find(@Param("id") long id);

    /** 锁定 */
    Settlement lock(@Param("id") long id);

    /** 同章是否存在更新的采用版本（旧版本晚到一律让位，不覆盖新版本） */
    default boolean hasNewerRevision(long chapterId, long revision) {
        var wrapper = new LambdaQueryWrapper<ChapterSettlement>()
                .eq(ChapterSettlement::getChapterId, chapterId)
                .gt(ChapterSettlement::getContentRevision, revision);
        return SqlHelper.execute(ChapterSettlement.class, m -> m.selectCount(wrapper)) > 0;
    }

    /** 同书是否存在尚未完成核心结算的前序章（按章序推进正式状态） */
    default boolean hasPendingPredecessor(long bookId, int ordinal) {
        var wrapper = new LambdaQueryWrapper<ChapterSettlement>()
                .eq(ChapterSettlement::getBookId, bookId)
                .lt(ChapterSettlement::getOrdinal, ordinal)
                .in(ChapterSettlement::getCoreStatus, "PENDING", "FAILED");
        return SqlHelper.execute(ChapterSettlement.class, m -> m.selectCount(wrapper)) > 0;
    }

    /** 同章已核心结算过的最新版本（改稿重结算与后缀重建判定） */
    default Long settledRevision(long chapterId, long id) {
        QueryWrapper<ChapterSettlement> wrapper = new QueryWrapper<ChapterSettlement>()
                .select("MAX(content_revision)")
                .eq("chapter_id", chapterId)
                .eq("core_status", "DONE")
                .ne("id", id);
        List<Object> rows = SqlHelper.execute(ChapterSettlement.class, m -> m.selectObjs(wrapper));
        if (rows == null || rows.isEmpty() || rows.get(0) == null) {
            return null;
        }
        return ((Number) rows.get(0)).longValue();
    }

    /** 初始化状态 */
    int initState(@Param("bookId") long bookId);

    /** 锁定状态 */
    BookState lockState(@Param("bookId") long bookId);

    /** L2：非锁定读取结算水位（接续门禁；水位单调递增，无需加锁）。 */
    BookState state(@Param("bookId") long bookId);

    record WaitingRun(long id, long version) {}

    /** L2：等待正式结算水位的整书任务（核心结算推进后唤醒）。 */
    List<WaitingRun> waitingRuns(@Param("bookId") long bookId);

    /** 推进Watermark */
    int advanceWatermark(@Param("bookId") long bookId, @Param("ordinal") int ordinal);

    /** 标记Rebuild */
    int markRebuildFrom(@Param("bookId") long bookId, @Param("ordinal") int ordinal);

    /** L2：重建完成清除标记（CAS：仅当标记仍指向该章时置空，幂等） */
    int clearRebuildFrom(@Param("bookId") long bookId, @Param("ordinal") int ordinal);

    /** 标记核心完成 */
    default int markCoreDone(long id) {
        LambdaUpdateWrapper<ChapterSettlement> wrapper = new LambdaUpdateWrapper<ChapterSettlement>()
                .set(ChapterSettlement::getCoreStatus, "DONE")
                .eq(ChapterSettlement::getId, id)
                .in(ChapterSettlement::getCoreStatus, "PENDING", "FAILED");
        return SqlHelper.execute(ChapterSettlement.class, m -> m.update(null, wrapper));
    }

    /** 核心结算契约失败（终态）：登记原因，不再自动重试；由新采用版本换版解除阻塞 */
    default int markCoreFailed(long id, String failure) {
        LambdaUpdateWrapper<ChapterSettlement> wrapper = new LambdaUpdateWrapper<ChapterSettlement>()
                .set(ChapterSettlement::getCoreStatus, "FAILED")
                .set(ChapterSettlement::getCoreFailure, failure)
                .eq(ChapterSettlement::getId, id)
                .in(ChapterSettlement::getCoreStatus, "PENDING", "FAILED");
        return SqlHelper.execute(ChapterSettlement.class, m -> m.update(null, wrapper));
    }

    /** 旧版本被新采用版本取代：未完成阶段全部作废；已完成保持审计（投影由新版本覆盖） */
    int supersedeStages(@Param("id") long id);

    /** 标记RAG完成 */
    default int markRagDone(long id) {
        LambdaUpdateWrapper<ChapterSettlement> wrapper = new LambdaUpdateWrapper<ChapterSettlement>()
                .set(ChapterSettlement::getRagStatus, "DONE")
                .set(ChapterSettlement::getRagRetryAt, null)
                .eq(ChapterSettlement::getId, id)
                .in(ChapterSettlement::getRagStatus, "PENDING", "FAILED");
        return SqlHelper.execute(ChapterSettlement.class, m -> m.update(null, wrapper));
    }

    /** 标记RAG失败的 */
    int markRagFailed(@Param("id") long id, @Param("retryAt") Instant retryAt);

    /** 书级 RAG 警告（Embedding 鉴权失败等确定性故障；成功后清除）。 */
    record RagWarning(String code, String message, Instant at) {}

    /** RAG警告 */
    RagWarning ragWarning(@Param("bookId") long bookId);

    /** 标记RAG警告 */
    int markRagWarning(@Param("bookId") long bookId, @Param("code") String code,
                       @Param("message") String message, @Param("at") Instant at);

    /** 清空RAG警告 */
    int clearRagWarning(@Param("bookId") long bookId);

    /** 标记Wiki完成 */
    default int markWikiDone(long id) {
        LambdaUpdateWrapper<ChapterSettlement> wrapper = new LambdaUpdateWrapper<ChapterSettlement>()
                .set(ChapterSettlement::getWikiStatus, "DONE")
                .set(ChapterSettlement::getWikiRetryAt, null)
                .eq(ChapterSettlement::getId, id)
                .in(ChapterSettlement::getWikiStatus, "PENDING", "FAILED");
        return SqlHelper.execute(ChapterSettlement.class, m -> m.update(null, wrapper));
    }

    /** 标记Wiki失败的 */
    int markWikiFailed(@Param("id") long id, @Param("retryAt") Instant retryAt);

    /** 补偿扫描：按书内章序取待推进的结算记录（核心未完成或 RAG/Wiki 到期可重试） */
    List<Long> due(@Param("limit") int limit);

    /**
     * 前缀内已被正式结算账本跟踪的最大章序（无结算记录返回 null）。
     * 章节创作台/手工编辑直接写入的章节没有结算记录，不应阻塞整书接续。
     */
    Integer maxSettlementOrdinal(@Param("bookId") long bookId, @Param("prefix") int prefix);

    /** 前缀内是否存在尚未完成核心结算的采用记录（PENDING/FAILED）。 */
    boolean hasUnsettledPrefix(@Param("bookId") long bookId, @Param("prefix") int prefix);

    /** 同书章序在当前章之后、核心仍 PENDING 的最早一条结算（BLOCKED 级联唤醒用） */
    List<Long> pendingSuccessors(@Param("bookId") long bookId, @Param("ordinal") int ordinal, @Param("limit") int limit);
}
