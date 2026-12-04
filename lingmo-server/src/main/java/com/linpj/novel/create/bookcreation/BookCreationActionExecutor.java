package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.pojo.pipeline.ActionReceipt;
import com.linpj.novel.create.pojo.pipeline.ActionReceipt.Status;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookCreationActionExecutor {
    private final BookChapterExecutionService chapters;

    public BookCreationActionExecutor(BookChapterExecutionService chapters) {
        this.chapters = chapters;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public ActionReceipt execute(ValidatedCreationAction action) {
        return switch (action.action()) {
            case GENERATE_NEXT -> {
                var chapter = action.chapter();
                long taskId = chapters.dispatch(action.bookRunId(), chapter.chapterKey(), chapter.nextAttempt());
                yield new ActionReceipt(action.actionId(), action.bookRunId(), taskId, Status.DISPATCHED);
            }
            case FINISH -> new ActionReceipt(action.actionId(), action.bookRunId(), null, Status.FINISH_VERIFIED);
            default -> throw new IllegalStateException("整书动作没有可用执行器");
        };
    }
}
