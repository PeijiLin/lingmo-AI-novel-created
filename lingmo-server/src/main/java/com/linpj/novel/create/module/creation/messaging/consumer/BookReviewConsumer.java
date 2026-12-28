package com.linpj.novel.create.module.creation.messaging.consumer;

import com.linpj.novel.create.module.creation.bookcreation.chapter.BookReviewWorker;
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

/** L5 卷末审查消息：独立 group，避免与章节/导演消费者互相阻塞。 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookReviewConsumer {

    /** LOG */
    private static final Logger LOG = LoggerFactory.getLogger(BookReviewConsumer.class);
    /** RETRYDELAY */
    private static final Duration RETRY_DELAY = Duration.ofSeconds(15);
    /** 工作者 */
    private final BookReviewWorker worker;

    public BookReviewConsumer(BookReviewWorker worker) {
        this.worker = worker;
    }

    /** 消息 */
    @KafkaListener(topics = CreationTopics.BOOK_CREATION, groupId = "novel-book-review", batch = "false",
            properties = {"max.poll.records=1", "max.poll.interval.ms=3600000"})
    public void onMessage(String json, Acknowledgment acknowledgment) {
        Envelope message;
        try {
            message = JsonUtil.fromJson(json, Envelope.class);
        } catch (RuntimeException e) {
            LOG.warn("忽略无法解析的整书卷末审查消息");
            acknowledgment.acknowledge();
            return;
        }
        if (message != null && CreationTaskKind.BOOK_REVIEW.name().equals(message.eventType())
                && message.payload() != null) {
            try {
                worker.process(message.payload().taskId());
            } catch (RuntimeException e) {
                LOG.warn("卷末审查消息待重投 taskId={}", message.payload().taskId(), e);
                acknowledgment.nack(RETRY_DELAY);
                return;
            }
        }
        acknowledgment.acknowledge();
    }

    /** 信封记录类 */
    private record Envelope(String eventType, Payload payload) {}

    /** 载荷记录类 */
    private record Payload(long taskId) {}
}
