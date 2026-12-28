package com.linpj.novel.create.module.creation.messaging.consumer;

import com.linpj.novel.create.module.creation.bookcreation.run.BookRunAdvancer;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;
import com.linpj.novel.create.common.constant.CreationTopics;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** 书籍运行消费者 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookRunConsumer {
    /** LOG */
    private static final Logger LOG = LoggerFactory.getLogger(BookRunConsumer.class);
    /** 推进器 */
    private final BookRunAdvancer advancer;

    public BookRunConsumer(BookRunAdvancer advancer) {
        this.advancer = advancer;
    }

    /** 消息 */
    @KafkaListener(topics = CreationTopics.BOOK_CREATION, groupId = "novel-book-run", batch = "false",
            properties = {"max.poll.records=1", "max.poll.interval.ms=3600000"})
    public void onMessage(String json, Acknowledgment acknowledgment) {
        Envelope envelope;
        try {
            envelope = JsonUtil.fromJson(json, Envelope.class);
        } catch (RuntimeException e) {
            LOG.warn("忽略无法解析的整书任务事件");
            acknowledgment.acknowledge();
            return;
        }
        if (envelope != null && BookRunWakeup.EVENT_TYPE.equals(envelope.eventType())
                && envelope.payload() != null && envelope.payload().runId() > 0) {
            try {
                advance(envelope.payload());
            } catch (RuntimeException e) {
                LOG.warn("整书任务事件待重投 runId={}, cause={}", envelope.payload().runId(), e.getClass().getSimpleName());
                acknowledgment.nack(Duration.ofSeconds(15));
                return;
            }
        }
        acknowledgment.acknowledge();
    }

    /** 推进 */
    private void advance(BookRunWakeup.Event event) {
        try {
            advancer.advance(event);
        } catch (BookRunAdvancer.Blocked blocked) {
            advancer.recordBlock(blocked);
        }
    }

    /** 信封记录类 */
    private record Envelope(String eventType, BookRunWakeup.Event payload) {}
}
