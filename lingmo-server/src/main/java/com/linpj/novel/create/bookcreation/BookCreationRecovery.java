package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.mapper.novel.BookCreationRecoveryMapper;
import com.linpj.novel.create.mapper.novel.BookModelCallMapper;
import com.linpj.novel.create.pojo.pipeline.CreationTaskKind;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookCreationRecovery {
    private final BookCreationRecoveryMapper mapper;
    private final BookCreationExecution execution;
    private final BookRunWakeup wakeup;
    private final BookModelCallMapper calls;

    public BookCreationRecovery(BookCreationRecoveryMapper mapper, BookCreationExecution execution, BookRunWakeup wakeup,
                                BookModelCallMapper calls) {
        this.mapper = mapper;
        this.execution = execution;
        this.wakeup = wakeup;
        this.calls = calls;
    }

    @Scheduled(fixedDelay = 10_000)
    @Transactional
    public void recover() {
        for (var task : mapper.claimable()) {
            execution.requeue(task.id(), CreationTaskKind.valueOf(task.kind()));
        }
        for (var task : mapper.cancelledExpired()) {
            if (mapper.abandonCancelled(task.id(), task.generation()) == 1) {
                wakeup.afterChild(task.runId(), task.id());
            }
        }
        for (var run : mapper.stalledRuns()) {
            wakeup.retryTransition(run.id(), run.version());
        }
        calls.markOrphaned();
    }
}
