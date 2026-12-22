package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.agent.BookReviewAgent;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.mapper.BookVolumeReviewMapper.Row;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.bookcreation.model.BookReviewTaskParams;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.module.creation.bookcreation.model.VolumeReviewContent;
import com.linpj.novel.create.module.creation.bookcreation.model.VolumeReviewInput;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseHeartbeat;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelCalls;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeReviewService;

/** L5 审查 worker：claim → 模型审查（台账包装）→ finish；业务失败落 FAILED 而非吞死。 */
class BookReviewWorkerTest {

    private final BookCreationExecution executions = mock(BookCreationExecution.class);
    private final BookVolumeReviewService reviews = mock(BookVolumeReviewService.class);
    private final BookReviewAgent agent = mock(BookReviewAgent.class);
    private final BookLeaseHeartbeat heartbeats = mock(BookLeaseHeartbeat.class);
    private final BookModelCalls modelCalls = mock(BookModelCalls.class);
    private final BookLeaseHeartbeat.Watch watch = mock(BookLeaseHeartbeat.Watch.class);
    private final BookReviewWorker worker = new BookReviewWorker(executions, reviews, agent, heartbeats, modelCalls);

    private final BookExecutionClaim claim = new BookExecutionClaim(77L, 8L, 12L, 3L,
            JsonUtil.toJson(new BookReviewTaskParams(55L, 31L, 1, 2)), 31L);
    private final Row row = new Row(55L, 8L, 31L, 12L, null, 1, 2, false, "AUTHOR", null, 77L, "GENERATING",
            1, "fp", "[]", null, null, null, Instant.now(), Instant.now());

    @Test
    void successfulReviewFinishesWithModelContent() {
        when(executions.claim(77L, CreationTaskKind.BOOK_REVIEW)).thenReturn(claim);
        when(heartbeats.start(any())).thenReturn(watch);
        when(reviews.loadGenerating(55L)).thenReturn(row);
        var input = new VolumeReviewInput(1, 2, false, List.of(), List.of());
        when(reviews.reviewInput(55L)).thenReturn(input);
        var content = new VolumeReviewContent("总览", List.of());
        when(agent.generate(eq(input), any())).thenReturn(content);
        when(modelCalls.execute(eq(claim), eq("BOOK_REVIEW"), any())).thenAnswer(invocation -> {
            Supplier<?> supplier = invocation.getArgument(2);
            return supplier.get();
        });

        worker.process(77L);

        verify(reviews).finish(claim, 55L, content);
        verify(reviews, never()).fail(any(), anyLong(), anyString(), anyString());
    }

    @Test
    void businessFailureMarksTheReviewFailedInsteadOfThrowing() {
        when(executions.claim(77L, CreationTaskKind.BOOK_REVIEW)).thenReturn(claim);
        when(heartbeats.start(any())).thenReturn(watch);
        when(reviews.loadGenerating(55L)).thenReturn(row);
        when(reviews.reviewInput(55L)).thenReturn(new VolumeReviewInput(1, 2, false, List.of(), List.of()));
        when(agent.generate(any(), any())).thenThrow(new BusinessException(ErrorCode.SYSTEM_ERROR, "模型契约无效"));
        when(modelCalls.execute(eq(claim), eq("BOOK_REVIEW"), any())).thenAnswer(invocation -> {
            Supplier<?> supplier = invocation.getArgument(2);
            return supplier.get();
        });

        worker.process(77L);

        verify(reviews).fail(claim, 55L, "RESPONSE", "模型契约无效");
        verify(reviews, never()).finish(any(), anyLong(), any());
    }
}
