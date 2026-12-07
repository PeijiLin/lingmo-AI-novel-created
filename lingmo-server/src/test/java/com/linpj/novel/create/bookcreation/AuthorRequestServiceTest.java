package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.context.UserStatusContext;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.mapper.novel.AuthorRequestMapper;
import com.linpj.novel.create.mapper.novel.AuthorRequestMapper.Row;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper.Run;
import com.linpj.novel.create.pojo.dto.BookCreationAuthorRequestReply;
import com.linpj.novel.create.pojo.pipeline.BookCreationDecisionContext.ReplyType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthorRequestServiceTest {
    private static final String REQUEST_ID = "a0c6b43b-14e1-4b05-8a99-1817d479bb68";
    private static final long RUN_ID = 31;

    private final AuthorRequestMapper requests = mock(AuthorRequestMapper.class);
    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookCreationExecution executions = mock(BookCreationExecution.class);
    private final BookRunWakeup wakeup = mock(BookRunWakeup.class);
    private final AuthorRequestService service = new AuthorRequestService(requests, runs, executions, wakeup);

    @AfterEach
    void clearUser() {
        UserStatusContext.clear();
    }

    @Test
    void directorAnswerQueuesTheNextRoundAndIsRecorded() {
        UserStatusContext.set("userId", 9L);
        Run run = run("WAITING_CONFIRMATION", "AUTHOR_QUESTION");
        Row pending = row("PENDING", 1, "QUESTION", null, null);
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run);
        when(requests.lockPending(8L, RUN_ID, REQUEST_ID)).thenReturn(pending);
        when(requests.answer(pending.id(), 1L, "ANSWER", "保留", 9L)).thenReturn(1);
        when(runs.transition(RUN_ID, 4L, "QUEUED", null, null)).thenReturn(1);
        when(requests.findByRequestId(REQUEST_ID)).thenReturn(row("ANSWERED", 2, "QUESTION", "ANSWER", "保留"));

        var result = service.respond(8L, RUN_ID, UUID.fromString(REQUEST_ID),
                new BookCreationAuthorRequestReply(1, "ANSWER", "保留", null));

        assertEquals("ANSWERED", result.status());
        verify(runs).transition(RUN_ID, 4L, "QUEUED", null, null);
        verify(wakeup).afterTransition(RUN_ID, 5L);
    }

    @Test
    void answeringAFinishedRunExpiresTheRequestInsteadOfResuming() {
        Run run = run("CANCELLED", null);
        Row pending = row("PENDING", 1, "QUESTION", null, null);
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run);
        when(requests.lockPending(8L, RUN_ID, REQUEST_ID)).thenReturn(pending);

        assertThrows(BusinessException.class, () -> service.respond(8L, RUN_ID, UUID.fromString(REQUEST_ID),
                new BookCreationAuthorRequestReply(1, "ANSWER", "保留", null)));

        verify(requests).expire(RUN_ID);
        verify(requests, never()).answer(anyLong(), anyLong(), anyString(), any(), any());
    }

    @Test
    void duplicateAnswerIsIdempotent() {
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION", "AUTHOR_QUESTION"));
        when(requests.lockPending(8L, RUN_ID, REQUEST_ID)).thenReturn(row("ANSWERED", 2, "QUESTION", "ANSWER", "保留"));

        var result = service.respond(8L, RUN_ID, UUID.fromString(REQUEST_ID),
                new BookCreationAuthorRequestReply(1, "ANSWER", "保留", null));

        assertEquals(2, result.version());
        verify(requests, never()).answer(anyLong(), anyLong(), anyString(), any(), any());
        verify(runs, never()).transition(anyLong(), anyLong(), anyString(), any(), any());
    }

    @Test
    void directorRequestWithExecutionTaskStaysAnswerableWhileWaitingConfirmation() {
        // A7 真实复跑暴露：导演问询带导演执行任务 ID，运行态却是 WAITING_CONFIRMATION；
        // 若按章内问询要求 RUNNING/PAUSING 会永久无法答复。
        UserStatusContext.set("userId", 9L);
        Run run = run("WAITING_CONFIRMATION", "AUTHOR_QUESTION");
        Row pending = new Row(1L, REQUEST_ID, RUN_ID, 12L, "DIRECTOR", 56L, null, null, null, null, null, null,
                null, "QUESTION", "问题", "a".repeat(64), "PENDING", 1, null, null, null, null, null, Instant.now());
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run);
        when(requests.lockPending(8L, RUN_ID, REQUEST_ID)).thenReturn(pending);
        when(requests.answer(pending.id(), 1L, "ANSWER", "直接推进", 9L)).thenReturn(1);
        when(runs.transition(RUN_ID, 4L, "QUEUED", null, null)).thenReturn(1);
        when(requests.findByRequestId(REQUEST_ID)).thenReturn(row("ANSWERED", 2, "QUESTION", "ANSWER", "直接推进"));

        var result = service.respond(8L, RUN_ID, UUID.fromString(REQUEST_ID),
                new BookCreationAuthorRequestReply(1, "ANSWER", "直接推进", null));

        assertEquals("ANSWERED", result.status());
        verify(runs).transition(RUN_ID, 4L, "QUEUED", null, null);
        verify(executions, never()).resumeSuspended(anyLong());
    }

    @Test
    void staleVersionIsRejected() {
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION", "AUTHOR_QUESTION"));
        when(requests.lockPending(8L, RUN_ID, REQUEST_ID)).thenReturn(row("PENDING", 2, "QUESTION", null, null));

        assertThrows(BusinessException.class, () -> service.respond(8L, RUN_ID, UUID.fromString(REQUEST_ID),
                new BookCreationAuthorRequestReply(1, "ANSWER", "保留", null)));
        verify(requests, never()).answer(anyLong(), anyLong(), anyString(), any(), any());
    }

    @Test
    void pendingReplyIsExposedOnceUntilConsumed() {
        when(requests.findAnswered(RUN_ID)).thenReturn(row("ANSWERED", 2, "REWRITE_AUTHORIZATION", "APPROVE", "可以"));

        var reply = service.pendingReply(RUN_ID);

        assertEquals(ReplyType.APPROVE, reply.type());
        assertEquals("可以", reply.text());
    }

    private static Run run(String status, String wait) {
        return new Run(RUN_ID, 8, 12, 3, null, "AUTONOMOUS", "STANDARD", 1, 3, "{}", "{}", status, 4L,
                true, true, wait, null, "fingerprint", null, 7L);
    }

    private static Row row(String status, long version, String type, String replyType, String replyText) {
        return new Row(1L, REQUEST_ID, RUN_ID, null, "DIRECTOR", null, null, null, null, null, null,
                null, null, type, "问题", "a".repeat(64), status, version, replyType, replyText, null,
                replyType == null ? null : Instant.now(), null, Instant.now());
    }
}
