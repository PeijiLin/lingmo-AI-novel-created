package com.linpj.novel.create.consumer;

import com.linpj.novel.create.agent.BookPlannerAgent;
import com.linpj.novel.create.bookcreation.BookCreationExecution;
import com.linpj.novel.create.bookcreation.BookPlanService;
import com.linpj.novel.create.constant.CreationTopics;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.mapper.novel.BookInfoMapper;
import com.linpj.novel.create.pojo.pipeline.BookPlanningContext;
import com.linpj.novel.create.pojo.pipeline.CreationTaskKind;
import com.linpj.novel.create.utils.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookPlanConsumer {
    private static final Logger LOG = LoggerFactory.getLogger(BookPlanConsumer.class);
    private static final CreationTaskKind KIND = CreationTaskKind.BOOK_PLANNING;

    private final BookPlanService plans;
    private final BookPlannerAgent planner;
    private final BookCreationExecution executions;
    private final BookInfoMapper books;

    public BookPlanConsumer(BookPlanService plans, BookPlannerAgent planner, BookCreationExecution executions,
                            BookInfoMapper books) {
        this.plans = plans;
        this.planner = planner;
        this.executions = executions;
        this.books = books;
    }

    @KafkaListener(topics = CreationTopics.BOOK_CREATION, groupId = "novel-book-planning",
            batch = "false", properties = "max.poll.records=1")
    public void onMessage(String json, Acknowledgment acknowledgment) {
        Envelope message = JsonUtil.fromJson(json, Envelope.class);
        if (message != null && KIND.name().equals(message.eventType()) && message.payload() != null) {
            process(message.payload().taskId());
        }
        acknowledgment.acknowledge();
    }

    private void process(long taskId) {
        if (taskId <= 0) {
            return;
        }
        var task = executions.claim(taskId, KIND);
        if (task == null) {
            return;
        }
        try {
            var plan = plans.get(task.bookId(), task.planId());
            var source = plan.sourcePlanId() == null ? null : plans.get(plan.bookId(), plan.sourcePlanId()).content();
            var book = books.selectById(plan.bookId());
            var context = JsonUtil.fromJson(task.params(), BookPlanningContext.class);
            plans.finishGeneration(task, planner.generate(book, plan.intent(), source, context));
        } catch (RuntimeException e) {
            LOG.warn("整书规划生成失败 taskId={}, cause={}", taskId, e.getClass().getSimpleName());
            String reason = e instanceof BusinessException ? e.getMessage() : "规划生成失败，请重新发起规划";
            plans.failGeneration(task, reason);
        }
    }

    private record Envelope(String eventType, Payload payload) {
    }

    private record Payload(long taskId) {
    }
}
