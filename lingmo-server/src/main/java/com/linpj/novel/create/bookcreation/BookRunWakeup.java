package com.linpj.novel.create.bookcreation;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookRunWakeup {
    public static final String EVENT_TYPE = "BOOK_RUN_ADVANCE";
    private final CreationOutbox outbox;

    public BookRunWakeup(CreationOutbox outbox) {
        this.outbox = outbox;
    }

    public record Event(long runId, Long version) {}

    void afterTransition(long runId, long version) {
        enqueue("book-run:" + runId + ":version:" + version, new Event(runId, version));
    }

    void afterChild(long runId, long taskId) {
        enqueue("book-run:" + runId + ":child:" + taskId, new Event(runId, null));
    }

    void afterContinuity(long runId, long candidateId, long taskId) {
        enqueue("book-run:" + runId + ":continuity:" + candidateId + ":" + taskId, new Event(runId, null));
    }

    void retryTransition(long runId, long version) {
        afterTransition(runId, version);
        outbox.reopen("book-run:" + runId + ":version:" + version);
    }

    private void enqueue(String key, Event event) {
        outbox.enqueue(key, EVENT_TYPE, Long.toString(event.runId()), event);
    }
}
