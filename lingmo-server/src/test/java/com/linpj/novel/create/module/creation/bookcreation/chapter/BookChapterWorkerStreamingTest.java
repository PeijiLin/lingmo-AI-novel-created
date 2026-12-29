package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelCalls;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseHeartbeat;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunEventPublisher;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService.CandidateJournal;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService.CandidateOutcome;
import com.linpj.novel.create.module.creation.pipeline.ProgressEmitter;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult.SafetyDisposition;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageEvent;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.security.InputGuard;
import com.linpj.novel.create.module.creation.security.SafetyAuditService;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BookChapterWorker 流式桥接单元测试：验证 CandidateJournal 透传 stage/delta 及无 publisher 退化。
 */
class BookChapterWorkerStreamingTest {

    private static final long TASK = 31L;
    private static final long RUN = 10L;
    private static final int ORDINAL = 3;
    private static final String FINGERPRINT = "a".repeat(64);
    private static final UUID KEY = UUID.fromString("980f61b9-9578-43b8-811f-84390ea3fb42");

    private final BookChapterExecutionService execution = mock(BookChapterExecutionService.class);
    private final CreationPipelineService pipeline = mock(CreationPipelineService.class);
    private final BookLeaseHeartbeat heartbeats = mock(BookLeaseHeartbeat.class);
    private final BookModelCalls modelCalls = mock(BookModelCalls.class);
    private final AuthorRequestService authorRequests = mock(AuthorRequestService.class);
    private final BookRunEventPublisher eventPublisher = mock(BookRunEventPublisher.class);

    @Test
    void worker_withEventPublisher_bridgesStageAndDelta_andResetsOnRevision() {
        var worker = new BookChapterWorker(execution, pipeline, new InputGuard(),
                mock(SafetyAuditService.class), heartbeats, modelCalls, authorRequests);
        worker.setEventPublisher(eventPublisher);

        var work = stubWork();
        var outcome = stubOutcome();
        when(execution.claim(TASK)).thenReturn(work.claim());
        when(execution.load(work.claim())).thenReturn(work);
        when(heartbeats.start(any())).thenReturn(mock(BookLeaseHeartbeat.Watch.class));
        when(pipeline.runCandidate(eq(TASK), eq(work.snapshot()), any(CandidateJournal.class), isNull()))
                .thenAnswer(invocation -> {
                    CandidateJournal journal = invocation.getArgument(2);
                    ProgressEmitter emitter = journal.progressEmitter();
                    emitter.emitStage(StageEvent.started(StageCode.WRITING, 1, 1));
                    emitter.emitContent("<think>internal</think>甲稿");
                    emitter.emitStage(StageEvent.revision(StageCode.WRITING, 2));
                    emitter.emitContent("乙稿");
                    emitter.complete();
                    return outcome;
                });

        worker.process(TASK);

        InOrder order = inOrder(eventPublisher);
        order.verify(eventPublisher).publishStage(RUN, KEY.toString(), ORDINAL, "WRITING", "STARTED", 0);
        order.verify(eventPublisher).publishDelta(RUN, KEY.toString(), ORDINAL, "甲稿", false);
        order.verify(eventPublisher).publishStage(RUN, KEY.toString(), ORDINAL, "WRITING", "REVISION", 2);
        order.verify(eventPublisher).publishDelta(RUN, KEY.toString(), ORDINAL, "乙稿", true);
        verify(execution).finish(work, outcome);
    }

    @Test
    void worker_withoutEventPublisher_usesDiscardingEmitter() {
        var worker = new BookChapterWorker(execution, pipeline, new InputGuard(),
                mock(SafetyAuditService.class), heartbeats, modelCalls, authorRequests);

        var work = stubWork();
        var outcome = stubOutcome();
        when(execution.claim(TASK)).thenReturn(work.claim());
        when(execution.load(work.claim())).thenReturn(work);
        when(heartbeats.start(any())).thenReturn(mock(BookLeaseHeartbeat.Watch.class));
        when(pipeline.runCandidate(eq(TASK), eq(work.snapshot()), any(CandidateJournal.class), isNull()))
                .thenAnswer(invocation -> {
                    CandidateJournal journal = invocation.getArgument(2);
                    assertSame(ProgressEmitter.discarding(), journal.progressEmitter());
                    return outcome;
                });

        worker.process(TASK);

        verify(execution).finish(work, outcome);
    }

    private static BookChapterExecutionService.Work stubWork() {
        var binding = new BookChapterExecutionService.Binding(RUN, KEY, 1, 22L, FINGERPRINT);
        var claim = new BookExecutionClaim(TASK, 8L, 13L, 2L, JsonUtil.toJson(binding), RUN);
        var card = new ChapterCard(KEY, "第三章 雨夜", "推进主线", "发现密信", 1800, "夜间", null);
        var snapshot = new BookCreationSnapshot(1, RUN, 8L, 13L, 3L, KEY, ORDINAL, 1, card,
                null, null, null, null, List.of(), null, List.of(), List.of(), List.of(), null, List.of(), false);
        return new BookChapterExecutionService.Work(claim, binding, snapshot);
    }

    private static CandidateOutcome stubOutcome() {
        var review = new ReviewReport();
        review.setApproved(true);
        var result = new PipelineFinalResult("乙稿", StageCode.WRITING.name(), 2, review, SafetyDisposition.PASSED);
        return new CandidateOutcome(result, new StageUsage(), false);
    }
}
