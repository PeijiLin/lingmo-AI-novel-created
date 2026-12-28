package com.linpj.novel.create.module.creation.messaging.consumer;

import com.linpj.novel.create.module.creation.agent.BookBibleAgent;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookBibleService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseHeartbeat;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelCalls;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;
import com.linpj.novel.create.common.constant.CreationTopics;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.bookcreation.model.BookBibleContent;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;

/**
 * 设定集生成消费者（P1）：领取 BOOK_BIBLE 任务 → Agent 生成 → 写草稿转 DRAFT。
 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookBibleConsumer {
    /** LOG */
    private static final Logger LOG = LoggerFactory.getLogger(BookBibleConsumer.class);
    /** KIND */
    private static final CreationTaskKind KIND = CreationTaskKind.BOOK_BIBLE;

    /** 设定集 */
    private final BookBibleService bibles;
    /** 智能体 */
    private final BookBibleAgent agent;
    /** 执行 */
    private final BookCreationExecution executions;
    /** 心跳 */
    private final BookLeaseHeartbeat heartbeats;
    /** 模型调用 */
    private final BookModelCalls modelCalls;

    public BookBibleConsumer(BookBibleService bibles, BookBibleAgent agent, BookCreationExecution executions,
                             BookLeaseHeartbeat heartbeats, BookModelCalls modelCalls) {
        this.bibles = bibles;
        this.agent = agent;
        this.executions = executions;
        this.heartbeats = heartbeats;
        this.modelCalls = modelCalls;
    }

    /** 消息 */
    @KafkaListener(topics = CreationTopics.BOOK_CREATION, groupId = "novel-book-bible",
            batch = "false", properties = {"max.poll.records=1", "max.poll.interval.ms=3600000"})
    public void onMessage(String json, Acknowledgment acknowledgment) {
        try {
            Envelope message = JsonUtil.fromJson(json, Envelope.class);
            if (message != null && KIND.name().equals(message.eventType()) && message.payload() != null) {
                process(message.payload().taskId());
            }
        } catch (RuntimeException e) {
            LOG.warn("设定集消息待重投: cause={}", e.getClass().getSimpleName());
            acknowledgment.nack(Duration.ofSeconds(15));
            return;
        }
        acknowledgment.acknowledge();
    }

    /** 处理 */
    private void process(long taskId) {
        if (taskId <= 0) {
            return;
        }
        var task = executions.claim(taskId, KIND);
        if (task == null) {
            return;
        }
        try (var watch = heartbeats.start(() -> executions.renew(task, KIND))) {
            BookBibleContent result;
            try {
                var context = parseContext(task);
                result = modelCalls.execute(task, "BOOK_BIBLE", () -> agent.generate(context));
            } catch (BookModelFailure failure) {
                watch.check();
                if (failure.scheduledAt() != null) {
                    executions.defer(task, KIND, failure);
                } else if (executions.fail(task.taskId(), KIND, task.generation(), failure.getMessage(),
                        failure.kind().name())) {
                    bibles.failGeneration(task, failure.getMessage());
                }
                return;
            } catch (BusinessException e) {
                watch.check();
                if (executions.fail(taskId, KIND, task.generation(), e.getMessage())) {
                    bibles.failGeneration(task, e.getMessage());
                }
                return;
            }
            watch.check();
            try {
                bibles.finishGeneration(task, result);
            } catch (BusinessException e) {
                executions.fail(taskId, KIND, task.generation(), e.getMessage());
                bibles.failGeneration(task, e.getMessage());
            }
        } catch (BookLeaseLost e) {
            LOG.info("设定集任务租约已失效 taskId={}", taskId);
        }
    }

    /** 解析上下文 */
    private static BookBibleService.BookBibleGenerationContext parseContext(BookExecutionClaim task) {
        var params = JsonUtil.fromJson(task.params(), Map.class);
        Object context = params == null ? null : params.get("context");
        if (context instanceof String json) {
            var parsed = JsonUtil.fromJson(json, BookBibleService.BookBibleGenerationContext.class);
            if (parsed != null) {
                return parsed;
            }
        }
        return new BookBibleService.BookBibleGenerationContext(null, null, null, null);
    }

    /** 信封记录类 */
    private record Envelope(String eventType, Payload payload) {
    }

    /** 载荷记录类 */
    private record Payload(long taskId) {
    }
}
