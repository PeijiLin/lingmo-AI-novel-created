package com.linpj.novel.create.module.creation.messaging.consumer;

import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuityWorker;
import com.linpj.novel.create.common.constant.CreationTopics;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** 书籍连续性消费者 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookContinuityConsumer {
    /** LOG */
    private static final Logger LOG = LoggerFactory.getLogger(BookContinuityConsumer.class);
    /** 工作者 */
    private final BookContinuityWorker worker;

    public BookContinuityConsumer(BookContinuityWorker worker) {
        this.worker = worker;
    }

    /** 消息 */
    @KafkaListener(topics = CreationTopics.BOOK_CREATION, groupId = "novel-book-extraction", batch = "false",
            properties = {"max.poll.records=1", "max.poll.interval.ms=3600000"})
    public void onMessage(String json, Acknowledgment ack) {
        Envelope event;
        try {
            event = JsonUtil.fromJson(json, Envelope.class);
        } catch (RuntimeException e) {
            ack.acknowledge();
            return;
        }
        if (event != null && CreationTaskKind.BOOK_EXTRACTION.name().equals(event.eventType()) && event.payload() != null) {
            try {
                worker.process(event.payload().taskId());
            } catch (RuntimeException e) {
                LOG.warn("连续性消息待重投 taskId={}, cause={}", event.payload().taskId(), e.getClass().getSimpleName());
                ack.nack(Duration.ofSeconds(15));
                return;
            }
        }
        ack.acknowledge();
    }

    /** 信封记录类 */
    private record Envelope(String eventType, Payload payload) {}
    /** 载荷记录类 */
    private record Payload(long taskId) {}
}
