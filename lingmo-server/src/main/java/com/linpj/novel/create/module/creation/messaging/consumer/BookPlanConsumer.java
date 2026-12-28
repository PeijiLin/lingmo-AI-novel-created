package com.linpj.novel.create.module.creation.messaging.consumer;

import com.linpj.novel.create.module.creation.agent.BookPlannerAgent;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookPlanService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseHeartbeat;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelCalls;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;
import com.linpj.novel.create.common.constant.CreationTopics;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.book.mapper.BookInfoMapper;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelRefResolver;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanningContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** 书籍计划消费者 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookPlanConsumer {
    /** LOG */
    private static final Logger LOG = LoggerFactory.getLogger(BookPlanConsumer.class);
    /** KIND */
    private static final CreationTaskKind KIND = CreationTaskKind.BOOK_PLANNING;
    /** EXTENSION */
    private static final CreationTaskKind EXTENSION = CreationTaskKind.BOOK_PLAN_EXTENSION;

    /** 计划 */
    private final BookPlanService plans;
    /** 规划器 */
    private final BookPlannerAgent planner;
    /** 执行 */
    private final BookCreationExecution executions;
    /** 书籍 */
    private final BookInfoMapper books;
    /** 心跳 */
    private final BookLeaseHeartbeat heartbeats;
    /** 模型调用 */
    private final BookModelCalls modelCalls;
    /** 用户模型引用解析（setter 注入；缺位保持平台路径） */
    private BookModelRefResolver modelRefs;

    public BookPlanConsumer(BookPlanService plans, BookPlannerAgent planner, BookCreationExecution executions,
                            BookInfoMapper books, BookLeaseHeartbeat heartbeats, BookModelCalls modelCalls) {
        this.plans = plans;
        this.planner = planner;
        this.executions = executions;
        this.books = books;
        this.heartbeats = heartbeats;
        this.modelCalls = modelCalls;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setModelRefs(BookModelRefResolver modelRefs) {
        this.modelRefs = modelRefs;
    }

    /** 消息 */
    @KafkaListener(topics = CreationTopics.BOOK_CREATION, groupId = "novel-book-planning",
            batch = "false", properties = {"max.poll.records=1", "max.poll.interval.ms=3600000"})
    public void onMessage(String json, Acknowledgment acknowledgment) {
        Envelope message;
        try {
            message = JsonUtil.fromJson(json, Envelope.class);
        } catch (RuntimeException e) {
            LOG.warn("忽略无法解析的整书规划消息");
            acknowledgment.acknowledge();
            return;
        }
        if (message != null && (KIND.name().equals(message.eventType())
                || EXTENSION.name().equals(message.eventType())) && message.payload() != null) {
            CreationTaskKind kind = EXTENSION.name().equals(message.eventType()) ? EXTENSION : KIND;
            try {
                process(message.payload().taskId(), kind);
            } catch (RuntimeException e) {
                LOG.warn("整书规划消息待重投 taskId={}, cause={}", message.payload().taskId(), e.getClass().getSimpleName());
                acknowledgment.nack(Duration.ofSeconds(15));
                return;
            }
        }
        acknowledgment.acknowledge();
    }

    /** 处理 */
    private void process(long taskId, CreationTaskKind kind) {
        if (taskId <= 0) {
            return;
        }
        var task = executions.claim(taskId, kind);
        if (task == null) {
            return;
        }
        try (var watch = heartbeats.start(() -> executions.renew(task, kind))) {
            BookPlanContent result;
            try {
                var plan = plans.get(task.bookId(), task.planId());
                var book = books.selectById(plan.bookId());
                var modelRef = modelRefs == null ? null
                        : modelRefs.resolveForBook(plan.bookId(), CreationMode.STANDARD);
                if (kind == EXTENSION) {
                    var extension = JsonUtil.fromJson(task.params(), com.linpj.novel.create.module.creation.bookcreation.model.BookPlanExtensionContext.class);
                    var source = plans.get(plan.bookId(), extension.sourcePlanId()).content();
                    result = modelCalls.execute(task, "BOOK_PLAN_EXTENSION",
                            () -> planner.extend(book, plan.intent(), source, extension, modelRef));
                } else {
                    var source = plan.sourcePlanId() == null ? null
                            : plans.get(plan.bookId(), plan.sourcePlanId()).content();
                    var context = JsonUtil.fromJson(task.params(), BookPlanningContext.class);
                    result = modelCalls.execute(task, "BOOK_PLANNING",
                            () -> planner.generate(book, plan.intent(), source, context, modelRef));
                }
            } catch (BookModelFailure failure) {
                watch.check();
                if (failure.scheduledAt() != null) {
                    executions.defer(task, kind, failure);
                } else if (kind == EXTENSION) {
                    plans.failExtension(task, failure.getMessage(), failure.kind());
                } else {
                    plans.failGeneration(task, failure.getMessage(), failure.kind());
                }
                return;
            } catch (BusinessException e) {
                watch.check();
                if (kind == EXTENSION) {
                    plans.failExtension(task, e.getMessage());
                } else {
                    plans.failGeneration(task, e.getMessage());
                }
                return;
            }
            watch.check();
            try {
                if (kind == EXTENSION) {
                    var extension = JsonUtil.fromJson(task.params(), com.linpj.novel.create.module.creation.bookcreation.model.BookPlanExtensionContext.class);
                    plans.finishExtension(task, result, extension);
                } else {
                    plans.finishGeneration(task, result);
                }
            } catch (BusinessException e) {
                if (kind == EXTENSION) {
                    plans.failExtension(task, e.getMessage());
                } else {
                    plans.failGeneration(task, e.getMessage());
                }
            }
        } catch (BookLeaseLost e) {
            LOG.info("整书规划租约已失效 taskId={}", taskId);
        }
    }

    /** 信封记录类 */
    private record Envelope(String eventType, Payload payload) {
    }

    /** 载荷记录类 */
    private record Payload(long taskId) {
    }
}
