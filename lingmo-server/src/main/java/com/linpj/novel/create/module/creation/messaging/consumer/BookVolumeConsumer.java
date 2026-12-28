package com.linpj.novel.create.module.creation.messaging.consumer;

import com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeWorker;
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

/** L1 卷细化消息：独立 group，避免与规划/章节/导演消费者互相阻塞。 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookVolumeConsumer {
    /** LOG */
    private static final Logger LOG = LoggerFactory.getLogger(BookVolumeConsumer.class);
    /** RETRYDELAY */
    private static final Duration RETRY_DELAY = Duration.ofSeconds(15);
    /** 工作者 */
    private final BookVolumeWorker worker;

    public BookVolumeConsumer(BookVolumeWorker worker) {
        this.worker = worker;
    }

    /** 消息 */
    @KafkaListener(topics = CreationTopics.BOOK_CREATION, groupId = "novel-book-volume", batch = "false",
            properties = {"max.poll.records=1", "max.poll.interval.ms=3600000"})
    public void onMessage(String json, Acknowledgment acknowledgment) {
        Envelope message;
        try {
            message = JsonUtil.fromJson(json, Envelope.class);
        } catch (RuntimeException e) {
            LOG.warn("忽略无法解析的整书卷细化消息");
            acknowledgment.acknowledge();
            return;
        }
        if (message != null && CreationTaskKind.BOOK_VOLUME_PLANNING.name().equals(message.eventType())
                && message.payload() != null) {
            try {
                worker.process(message.payload().taskId());
            } catch (RuntimeException e) {
                LOG.warn("整书卷细化消息待重投 taskId={}, cause={}", message.payload().taskId(),
                        e.getClass().getSimpleName());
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
