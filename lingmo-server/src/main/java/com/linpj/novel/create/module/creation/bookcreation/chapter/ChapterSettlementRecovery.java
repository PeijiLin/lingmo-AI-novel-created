package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.mapper.BookSettlementMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * M11 结算补偿扫描：每个协调周期按书内章序推进待结算记录。
 *
 * 覆盖：消息丢失/乱序阻塞后的核心结算续跑（BLOCKED 解除后由此驱动）、
 * 崩溃遗留的 PENDING 行、RAG/Wiki 退避到期的分阶段重试。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class ChapterSettlementRecovery {
    /** LOG */
    private static final Logger LOG = LoggerFactory.getLogger(ChapterSettlementRecovery.class);
    /** BATCHLIMIT */
    private static final int BATCH_LIMIT = 20;

    /** 书籍结算数据访问接口 */
    private final BookSettlementMapper storage;
    /** 结算 */
    private final ChapterSettlementService settlements;

    public ChapterSettlementRecovery(BookSettlementMapper storage, ChapterSettlementService settlements) {
        this.storage = storage;
        this.settlements = settlements;
    }

    /** compensate */
    @Scheduled(fixedDelay = 10_000)
    public void compensate() {
        for (long id : storage.due(BATCH_LIMIT)) {
            try {
                settlements.process(id);
            } catch (RuntimeException e) {
                LOG.warn("结算补偿重试失败: id={}, cause={}", id, e.getClass().getSimpleName());
            }
        }
    }
}
