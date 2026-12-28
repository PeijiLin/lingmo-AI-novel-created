package com.linpj.novel.create.module.creation.messaging.consumer;

import com.linpj.novel.create.module.creation.bookcreation.plan.BookAdoptionService;
import com.linpj.novel.create.module.creation.bookcreation.chapter.ChapterSettlementService;
import com.linpj.novel.create.common.constant.CreationTopics;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * M11 正式结算消费者（novel.book.creation / BOOK_CHAPTER_SETTLEMENT）。
 *
 * 与其余整书消费者一致：单条消费、失败 nack 退避重投；结算过程自身幂等，
 * 重复投递只会命中已完成阶段直接跳过。
 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class ChapterSettlementConsumer {
    /** LOG */
    private static final Logger LOG = LoggerFactory.getLogger(ChapterSettlementConsumer.class);
    /** 结算 */
    private final ChapterSettlementService settlements;

    public ChapterSettlementConsumer(ChapterSettlementService settlements) {
        this.settlements = settlements;
    }

    /** 消息 */
    @KafkaListener(topics = CreationTopics.BOOK_CREATION, groupId = "novel-book-settlement", batch = "false",
            properties = {"max.poll.records=1", "max.poll.interval.ms=3600000"})
    public void onMessage(String json, Acknowledgment ack) {
        Envelope event;
        try {
            event = JsonUtil.fromJson(json, Envelope.class);
        } catch (RuntimeException e) {
            ack.acknowledge();
            return;
        }
        if (event != null && BookAdoptionService.SETTLEMENT_EVENT.equals(event.eventType())
                && event.payload() != null) {
            try {
                settlements.process(event.payload().settlementId());
            } catch (RuntimeException e) {
                LOG.warn("章节结算消息待重投 id={}, cause={}", event.payload().settlementId(),
                        e.getClass().getSimpleName());
                ack.nack(Duration.ofSeconds(15));
                return;
            }
        }
        ack.acknowledge();
    }

    /** 信封记录类 */
    private record Envelope(String eventType, Payload payload) {}
    /** 载荷记录类 */
    private record Payload(long settlementId) {}
}
