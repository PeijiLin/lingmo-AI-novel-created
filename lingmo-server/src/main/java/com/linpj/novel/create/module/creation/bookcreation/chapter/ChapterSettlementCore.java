package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.mapper.BookSettlementMapper;
import com.linpj.novel.create.module.worldstate.service.StoryDigestService;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.worldstate.service.EventTimelineService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;

/**
 * M11 正式结算——核心阶段（事务提交）。
 *
 * 核心结算复用采用时已入库的候选抽取结果（chapter_settlement.extraction，
 * 即 M8 的 BookContinuity.State：章摘要 + 带正文证据的已核验事实），不再重跑模型：
 * 1. 滚动前情摘要按章序合并（代码合并，写入 story_digest）；
 * 2. EVENT 类已核验事实补入事件时间线（时间分型 UNKNOWN，仅作校验数据源）。
 *
 * 推进约束（事务内，按书状态行串行）：
 * - 乱序：存在未完成核心结算的前序章则阻塞（BLOCKED），由补偿扫描或后继消息驱动；
 * - 旧版晚到：同章存在更新采用版本则整行作废（SUPERSEDED），不覆盖新版本；
 * - 改稿重结算：同章已有更旧的已完成版本时，登记最早待重建章序（后缀重建水位）；
 * - 契约失败（抽取结果缺失或不满足 schemaVersion=1）：终态 FAILED 并登记原因，
 *   等待换版采用或人工处理，不进入自动重试。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class ChapterSettlementCore {
    enum Outcome {DONE, ALREADY_DONE, BLOCKED, SUPERSEDED, FAILED, MISSING}

    /** 书籍结算数据访问接口 */
    private final BookSettlementMapper storage;
    /** 概要 */
    private final StoryDigestService digests;
    /** 事件 */
    private final EventTimelineService events;
    /** 唤醒 */
    private final BookRunWakeup wakeup;

    public ChapterSettlementCore(BookSettlementMapper storage, StoryDigestService digests,
                                 EventTimelineService events, BookRunWakeup wakeup) {
        this.storage = storage;
        this.digests = digests;
        this.events = events;
        this.wakeup = wakeup;
    }

    /** 结算 */
    @Transactional
    public Outcome settle(long settlementId) {
        var row = storage.lock(settlementId);
        if (row == null) {
            return Outcome.MISSING;
        }
        switch (row.coreStatus()) {
            case "DONE" -> { return Outcome.ALREADY_DONE; }
            case "SUPERSEDED" -> { return Outcome.SUPERSEDED; }
            case "FAILED" -> { return Outcome.FAILED; }
            default -> { }
        }
        storage.initState(row.bookId());
        storage.lockState(row.bookId());
        if (storage.hasNewerRevision(row.chapterId(), row.contentRevision())) {
            storage.supersedeStages(settlementId);
            return Outcome.SUPERSEDED;
        }
        if (storage.hasPendingPredecessor(row.bookId(), row.ordinal())) {
            return Outcome.BLOCKED;
        }
        BookContinuity.State state;
        try {
            state = decode(row.extraction());
        } catch (RuntimeException e) {
            String failure = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            storage.markCoreFailed(settlementId, failure);
            return Outcome.FAILED;
        }
        Long settled = storage.settledRevision(row.chapterId(), settlementId);
        if (settled != null && settled < row.contentRevision()) {
            storage.markRebuildFrom(row.bookId(), row.ordinal());
        }
        digests.saveDigest(row.bookId(), row.chapterId(), ChapterSettlementService.mergeDigest(
                digests.getDigest(row.bookId()), row.ordinal(), row.title(), state.summary()));
        for (var fact : state.facts() == null ? List.<BookContinuity.VerifiedFact>of() : state.facts()) {
            if ("EVENT".equals(fact.kind())) {
                events.recordEvent(row.bookId(), row.chapterId(), null, "NORMAL", null,
                        state.storyTime(), row.chapterId(), fact.subject() + "：" + fact.detail(),
                        null, List.of(), null);
            }
        }
        if (storage.markCoreDone(settlementId) != 1) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "章节结算状态已变更，请重试");
        }
        storage.advanceWatermark(row.bookId(), row.ordinal());
        // L2：水位推进后唤醒等待接续的整书任务（同事务 outbox）。
        for (var waiting : storage.waitingRuns(row.bookId())) {
            wakeup.afterSettlement(waiting.id(), waiting.version());
        }
        return Outcome.DONE;
    }

    /** 解码 */
    private static BookContinuity.State decode(String extraction) {
        if (extraction == null || extraction.isBlank()) {
            throw new IllegalArgumentException("结算记录缺少候选抽取结果");
        }
        BookContinuity.State state = JsonUtil.fromJson(extraction, BookContinuity.State.class);
        if (state == null || state.schemaVersion() != 1
                || state.summary() == null || state.summary().isBlank()) {
            throw new IllegalArgumentException("候选抽取结果不满足 schemaVersion=1 契约");
        }
        return state;
    }
}
