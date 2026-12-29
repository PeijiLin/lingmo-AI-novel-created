package com.linpj.novel.create.module.creation.controller;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuityService;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookAdoptionService;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeReviewService;
import com.linpj.novel.create.module.creation.bookcreation.plan.DialogueService;
import com.linpj.novel.create.module.creation.bookcreation.plan.PlanProposalService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationRunService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunActivityService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunStreamHub;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunVo;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 整书创作 run SSE 流与轻量问题摘要端点单元测试。 */
class BookCreationRunStreamControllerTest {
    private static final long BOOK_ID = 8L;
    private static final long RUN_ID = 31L;

    private final BookCreationRunService runs = mock(BookCreationRunService.class);
    private final BookOwnershipService ownership = mock(BookOwnershipService.class);
    private final BookRunStreamHub streamHub = mock(BookRunStreamHub.class);
    private final BookCreationRunController controller = new BookCreationRunController(
            runs,
            ownership,
            mock(BookAdoptionService.class),
            mock(AuthorRequestService.class),
            mock(PlanProposalService.class),
            mock(BookVolumeReviewService.class),
            mock(BookContinuityService.class),
            mock(BookRunActivityService.class),
            mock(DialogueService.class));

    @Test
    void stream_verifiesOwnershipAndRunBelongingToBook_beforeSubscribing() {
        controller.setStreamHub(streamHub);
        when(runs.get(BOOK_ID, RUN_ID)).thenReturn(mock(BookCreationRunVo.class));
        when(streamHub.subscribe(RUN_ID)).thenReturn(Flux.empty());

        controller.stream(BOOK_ID, RUN_ID);

        InOrder order = inOrder(ownership, runs, streamHub);
        order.verify(ownership).requireOwnedBook(BOOK_ID);
        order.verify(runs).get(BOOK_ID, RUN_ID);
        order.verify(streamHub).subscribe(RUN_ID);
    }

    @Test
    void stream_rejectsCrossBookRunBeforeSubscribing() {
        controller.setStreamHub(streamHub);
        when(runs.get(BOOK_ID, RUN_ID)).thenThrow(new BusinessException(ErrorCode.NOT_FOUND_ERROR, "整书任务不存在"));

        assertThrows(BusinessException.class, () -> controller.stream(BOOK_ID, RUN_ID));

        verify(ownership).requireOwnedBook(BOOK_ID);
        verify(runs).get(BOOK_ID, RUN_ID);
        verifyNoInteractions(streamHub);
    }

    @Test
    void stream_rejectsForeignBookBeforeTouchingRunsOrHub() {
        controller.setStreamHub(streamHub);
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR)).when(ownership).requireOwnedBook(BOOK_ID);

        assertThrows(BusinessException.class, () -> controller.stream(BOOK_ID, RUN_ID));

        verifyNoInteractions(runs, streamHub);
    }

    @Test
    void stream_returnsFluxFromHub() {
        controller.setStreamHub(streamHub);
        when(runs.get(BOOK_ID, RUN_ID)).thenReturn(mock(BookCreationRunVo.class));
        ServerSentEvent<String> event = ServerSentEvent.<String>builder()
                .id("1")
                .event("snapshot")
                .data("{\"runId\":31}")
                .build();
        when(streamHub.subscribe(RUN_ID)).thenReturn(Flux.just(event));

        List<ServerSentEvent<String>> events = controller.stream(BOOK_ID, RUN_ID).collectList().block();

        assertNotNull(events);
        assertEquals(1, events.size());
        assertEquals("snapshot", events.get(0).event());
        assertEquals("{\"runId\":31}", events.get(0).data());
    }

    @Test
    void issues_returnsPendingContinuitySummaries() {
        UUID chapterKey = UUID.fromString("22dbbe64-7b97-40eb-8488-9e4db9ee451e");
        var issue = new BookCreationRunVo.PendingIssue(
                3, chapterKey, 19L, 2, "c1", "LOCKED", "第6章才揭晓身份", "CONFLICT", "提前揭露");
        when(runs.listPendingIssues(BOOK_ID, RUN_ID)).thenReturn(List.of(issue));

        var response = controller.issues(BOOK_ID, RUN_ID);

        InOrder order = inOrder(ownership, runs);
        order.verify(ownership).requireOwnedBook(BOOK_ID);
        order.verify(runs).listPendingIssues(BOOK_ID, RUN_ID);
        assertEquals(List.of(issue), response.getData());
    }

    @Test
    void issues_rejectsForeignBookBeforeQueryingRuns() {
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR)).when(ownership).requireOwnedBook(BOOK_ID);

        assertThrows(BusinessException.class, () -> controller.issues(BOOK_ID, RUN_ID));

        verifyNoInteractions(runs);
    }
}
