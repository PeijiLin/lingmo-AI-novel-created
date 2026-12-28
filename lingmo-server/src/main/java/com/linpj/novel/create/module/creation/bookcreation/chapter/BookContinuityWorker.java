package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.agent.ExtractionAgent;
import com.linpj.novel.create.common.exception.BusinessException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import static com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuityService.KIND;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseHeartbeat;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelCalls;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;

/** 书籍连续性工作者类 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookContinuityWorker {
    /** 执行 */
    private final BookCreationExecution executions;
    /** 连续性 */
    private final BookContinuityService continuity;
    /** 心跳 */
    private final BookLeaseHeartbeat heartbeats;
    /** 模型 */
    private final BookModelCalls model;
    /** 提取智能体 */
    private final ExtractionAgent extractor;

    public BookContinuityWorker(BookCreationExecution executions, BookContinuityService continuity,
                                BookLeaseHeartbeat heartbeats, BookModelCalls model, ExtractionAgent extractor) {
        this.executions = executions;
        this.continuity = continuity;
        this.heartbeats = heartbeats;
        this.model = model;
        this.extractor = extractor;
    }

    /** 处理 */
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
                // 抽取结果不可核验（缺证据/缺判定）时不再落 FAILED 死循环：合成全 UNKNOWN 的可裁定报告，
                // 作者可逐项裁定误报或定向重写；重试提取对确定性不可核验的结果只会复现同一失败。
                continuity.finish(work, BookContinuity.unresolvedReport(
                        snapshot.card(), checks, "连续性抽取结果缺少可验证的状态或证据"));
                return;
            }
            watch.check();
            continuity.finish(work, report);
        } catch (BookLeaseLost ignored) {
            // Recovery or a newer generation owns the result.
        }
    }
}
