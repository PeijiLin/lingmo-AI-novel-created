package com.linpj.novel.create.module.creation.bookcreation.run;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import com.linpj.novel.create.module.creation.bookcreation.outbox.CreationOutbox;

/** 书籍运行唤醒类 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookRunWakeup {
    /** EVENTTYPE */
    public static final String EVENT_TYPE = "BOOK_RUN_ADVANCE";
    /** 发件箱 */
    private final CreationOutbox outbox;

    public BookRunWakeup(CreationOutbox outbox) {
        this.outbox = outbox;
    }

    /** 事件记录类 */
    public record Event(long runId, Long version) {}

    /** 之后流转 */
    public void afterTransition(long runId, long version) {
        enqueue("book-run:" + runId + ":version:" + version, new Event(runId, version));
    }

    /** 之后子项 */
    public void afterChild(long runId, long taskId) {
        enqueue("book-run:" + runId + ":child:" + taskId, new Event(runId, null));
    }

    /** 之后连续性 */
    public void afterContinuity(long runId, long candidateId, long taskId) {
        enqueue("book-run:" + runId + ":continuity:" + candidateId + ":" + taskId, new Event(runId, null));
    }

    /** L2：正式结算水位推进后唤醒等待接续的任务（独立业务键，避免与既有转换事件去重）。 */
    public void afterSettlement(long runId, long version) {
        enqueue("book-run:" + runId + ":settlement:" + version, new Event(runId, version));
    }

    /** 重试流转 */
    void retryTransition(long runId, long version) {
        afterTransition(runId, version);
        outbox.reopen("book-run:" + runId + ":version:" + version);
    }

    /** 入队 */
    private void enqueue(String key, Event event) {
        outbox.enqueue(key, EVENT_TYPE, Long.toString(event.runId()), event);
    }
}
