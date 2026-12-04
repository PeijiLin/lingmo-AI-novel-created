package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.agent.ExtractionAgent;
import com.linpj.novel.create.exception.BusinessException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import static com.linpj.novel.create.bookcreation.BookContinuityService.KIND;

@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookContinuityWorker {
    private final BookCreationExecution executions;
    private final BookContinuityService continuity;
    private final BookLeaseHeartbeat heartbeats;
    private final BookModelCalls model;
    private final ExtractionAgent extractor;

    public BookContinuityWorker(BookCreationExecution executions, BookContinuityService continuity,
                                BookLeaseHeartbeat heartbeats, BookModelCalls model, ExtractionAgent extractor) {
        this.executions = executions;
        this.continuity = continuity;
        this.heartbeats = heartbeats;
        this.model = model;
        this.extractor = extractor;
    }

    public void process(long taskId) {
        if (taskId <= 0) {
            return;
        }
        var claim = executions.claim(taskId, KIND);
        if (claim == null) {
            return;
        }
        try (var watch = heartbeats.start(() -> executions.renew(claim, KIND))) {
            BookContinuityService.Work work;
            try {
                work = continuity.load(claim);
            } catch (BusinessException e) {
                continuity.fail(claim, e.getMessage(), null);
                return;
            }
            var snapshot = work.snapshot();
            var checks = BookContinuity.checks(snapshot.card(), snapshot.lockedConstraints(), snapshot.hasPriorContinuity());
            BookContinuity.Draft draft;
            try {
                draft = model.execute(claim, "BOOK_EXTRACTION:" + work.candidate().id(),
                        () -> extractor.extractContinuity(work.candidate().content(), snapshot.ordinal(),
                                snapshot.card().storyTime(), snapshot.extractionContext(), checks));
            } catch (BookModelFailure failure) {
                watch.check();
                if (failure.scheduledAt() != null) {
                    executions.defer(claim, KIND, failure);
                } else {
                    continuity.fail(claim, failure.getMessage(), failure.kind());
                }
                return;
            }
            BookContinuity.Report report;
            try {
                report = BookContinuity.validate(snapshot.ordinal(), snapshot.card(), checks, work.candidate().content(), draft);
            } catch (IllegalArgumentException invalid) {
                watch.check();
                continuity.fail(claim, "连续性抽取结果缺少可验证的状态或证据，可重试提取", null);
                return;
            }
            watch.check();
            continuity.finish(work, report);
        } catch (BookLeaseLost ignored) {
            // Recovery or a newer generation owns the result.
        }
    }
}
