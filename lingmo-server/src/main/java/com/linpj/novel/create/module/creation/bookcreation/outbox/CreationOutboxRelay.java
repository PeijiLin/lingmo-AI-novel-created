package com.linpj.novel.create.module.creation.bookcreation.outbox;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.linpj.novel.create.common.constant.CreationTopics;
import com.linpj.novel.create.module.creation.mapper.CreationOutboxMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/** 创建发件箱Relay类 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class CreationOutboxRelay {
    /** LOG */
    private static final Logger LOG = LoggerFactory.getLogger(CreationOutboxRelay.class);

    /** 映射器 */
    private final CreationOutboxMapper mapper;
    /** Kafka */
    private final KafkaTemplate<String, String> kafka;

    public CreationOutboxRelay(CreationOutboxMapper mapper, KafkaTemplate<String, String> kafka) {
        this.mapper = mapper;
        this.kafka = kafka;
    }

    /** deliver下一项 */
    @Scheduled(fixedDelay = 500)
    public void deliverNext() {
        var entry = mapper.claimNext();
        if (entry == null) {
            return;
        }
        var envelope = new JsonObject();
        envelope.addProperty("businessKey", entry.businessKey());
        envelope.addProperty("eventType", entry.eventType());
        envelope.add("payload", JsonParser.parseString(entry.payload()));
        try {
            kafka.send(CreationTopics.BOOK_CREATION, entry.partitionKey(), envelope.toString())
                    .get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            // 租期过后其他实例可接手，保留中断信号。
            Thread.currentThread().interrupt();
            return;
        } catch (Exception e) {
            int delay = 1 << Math.min(entry.deliveryAttempt(), 8);
            mapper.reschedule(entry.id(), entry.deliveryAttempt(), delay);
            LOG.warn("整书消息待重投 id={}, attempt={}, cause={}", entry.id(), entry.deliveryAttempt(),
                    e.getClass().getSimpleName());
            return;
        }
        mapper.markDelivered(entry.id(), entry.deliveryAttempt());
    }
}
