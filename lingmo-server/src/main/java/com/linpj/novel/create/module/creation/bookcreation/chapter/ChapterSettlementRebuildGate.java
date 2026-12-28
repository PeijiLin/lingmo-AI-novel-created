package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.mapper.BookSettlementMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;

/**
 * L2 重建水位门禁：改稿重结算登记的 rebuild_from_ordinal（最早待重建章序）在
 * 该章三阶段（核心 / RAG / Wiki）全部完成、且仍是当前生效版本后清除，
 * 并在同一事务内唤醒等待接续的整书任务。
 *
 * <p>清除采用 CAS（仅当标记仍指向该章时置空）：标记更早的重建未完成时不动；
 * 旧版晚到被作废的行不触发清除。清除失败/未发生时不唤醒，等待由下一次
 * 水位推进或补偿扫描驱动，不会出现"标记已清但任务仍在睡"的组合。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class ChapterSettlementRebuildGate {

    /** 书籍结算数据访问接口 */
    private final BookSettlementMapper storage;
    /** 唤醒 */
    private final BookRunWakeup wakeup;

    public ChapterSettlementRebuildGate(BookSettlementMapper storage, BookRunWakeup wakeup) {
        this.storage = storage;
        this.wakeup = wakeup;
    }

    /** 投影推进后调用（幂等）：满足条件则清除重建标记并唤醒等待任务 */
    @Transactional
    public void onProjectionComplete(long settlementId) {
        var row = storage.find(settlementId);
        if (row == null || storage.hasNewerRevision(row.chapterId(), row.contentRevision())) {
            return;
        }
        if (!"DONE".equals(row.coreStatus()) || !"DONE".equals(row.ragStatus())
                || !"DONE".equals(row.wikiStatus())) {
            return;
        }
        if (storage.clearRebuildFrom(row.bookId(), row.ordinal()) != 1) {
            return;
        }
        for (var waiting : storage.waitingRuns(row.bookId())) {
            wakeup.afterSettlement(waiting.id(), waiting.version());
        }
    }
}
