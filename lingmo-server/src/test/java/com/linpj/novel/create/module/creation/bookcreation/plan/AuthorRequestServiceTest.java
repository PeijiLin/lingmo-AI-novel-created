package com.linpj.novel.create.module.creation.bookcreation.plan;

import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.mapper.AuthorRequestMapper;
import com.linpj.novel.create.module.creation.mapper.AuthorRequestMapper.NewRequest;
import com.linpj.novel.create.module.creation.mapper.AuthorRequestMapper.Row;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.DialogueMessageMapper;
import com.linpj.novel.create.module.creation.pojo.BookCreationAuthorRequestReply;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ReplyType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationActionValidator;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;
import com.linpj.novel.create.module.creation.bookcreation.run.ValidatedCreationAction;

public class AuthorRequestServiceTest {
    private static final String REQUEST_ID = "a0c6b43b-14e1-4b05-8a99-1817d479bb68";
    private static final long RUN_ID = 31;
    private static final String OPTIONS = """
            [{"id":"window","label":"改细节：从窗翻入","description":"保留悬念","recommended":true},
             {"id":"unlock","label":"改前章设定：门未上锁"}]""";

    private final AuthorRequestMapper requests = mock(AuthorRequestMapper.class);
    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookCreationExecution executions = mock(BookCreationExecution.class);
    private final BookRunWakeup wakeup = mock(BookRunWakeup.class);
    private final DialogueMessageMapper messages = mock(DialogueMessageMapper.class);
    private final AuthorRequestService service = new AuthorRequestService(requests, runs, executions, wakeup, messages);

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
        when(requests.answer(pending.id(), 1L, "ANSWER", "保留", null, 9L)).thenReturn(1);
        when(runs.transition(RUN_ID, 4L, "QUEUED", null, null)).thenReturn(1);
        when(requests.findByRequestId(REQUEST_ID)).thenReturn(row("ANSWERED", 2, "QUESTION", "ANSWER", "保留"));

        var result = service.respond(8L, RUN_ID, UUID.fromString(REQUEST_ID),
                new BookCreationAuthorRequestReply(1, "ANSWER", "保留", null));

        assertEquals("ANSWERED", result.status());
        verify(runs).transition(RUN_ID, 4L, "QUEUED", null, null);
        verify(wakeup).afterTransition(RUN_ID, 5L);
    }

    @Test
    void optionQuestionAcceptsStructuredChoiceAndStoresOptionId() {
        UserStatusContext.set("userId", 9L);
        Row pending = optionRow("PENDING", 1, OPTIONS, true, null, null, null);
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION", "AUTHOR_QUESTION"));
        when(requests.lockPending(8L, RUN_ID, REQUEST_ID)).thenReturn(pending);
        when(requests.answer(pending.id(), 1L, "ANSWER", null, "window", 9L)).thenReturn(1);
        when(runs.transition(RUN_ID, 4L, "QUEUED", null, null)).thenReturn(1);
        when(requests.findByRequestId(REQUEST_ID))
                .thenReturn(optionRow("ANSWERED", 2, OPTIONS, true, "ANSWER", null, "window"));

        var result = service.respond(8L, RUN_ID, UUID.fromString(REQUEST_ID),
                new BookCreationAuthorRequestReply(1, "ANSWER", null, null, "window"));

        assertEquals("window", result.replyOptionId());
        verify(requests).answer(pending.id(), 1L, "ANSWER", null, "window", 9L);
        verify(runs).transition(RUN_ID, 4L, "QUEUED", null, null);
    }

    @Test
    void unknownOptionIdIsRejected() {
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION", "AUTHOR_QUESTION"));
        when(requests.lockPending(8L, RUN_ID, REQUEST_ID))
                .thenReturn(optionRow("PENDING", 1, OPTIONS, true, null, null, null));

        BusinessException error = assertThrows(BusinessException.class, () -> service.respond(8L, RUN_ID,
                UUID.fromString(REQUEST_ID), new BookCreationAuthorRequestReply(1, "ANSWER", null, null, "bogus")));

        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), error.getCode());
        verify(requests, never()).answer(anyLong(), anyLong(), anyString(), any(), any(), any());
    }

    @Test
    void choosingOtherRequiresTextWhenAllowOther() {
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION", "AUTHOR_QUESTION"));
        when(requests.lockPending(8L, RUN_ID, REQUEST_ID))
                .thenReturn(optionRow("PENDING", 1, OPTIONS, true, null, null, null));
        when(messages.findUndeliveredByRun(RUN_ID)).thenReturn(List.of());

        BusinessException error = assertThrows(BusinessException.class, () -> service.respond(8L, RUN_ID,
                UUID.fromString(REQUEST_ID), new BookCreationAuthorRequestReply(1, "ANSWER", "  ", null, null)));

        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), error.getCode());
        verify(requests, never()).answer(anyLong(), anyLong(), anyString(), any(), any(), any());
    }

    @Test
    void otherIsRejectedWhenAllowOtherIsFalse() {
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION", "AUTHOR_QUESTION"));
        when(requests.lockPending(8L, RUN_ID, REQUEST_ID))
                .thenReturn(optionRow("PENDING", 1, OPTIONS, false, null, null, null));

        assertThrows(BusinessException.class, () -> service.respond(8L, RUN_ID, UUID.fromString(REQUEST_ID),
                new BookCreationAuthorRequestReply(1, "ANSWER", "自定义", null, null)));
        verify(requests, never()).answer(anyLong(), anyLong(), anyString(), any(), any(), any());
    }

    @Test
    void legacyQuestionWithoutOptionsStillAcceptsFreeTextOnly() {
        UserStatusContext.set("userId", 9L);
        Row pending = row("PENDING", 1, "QUESTION", null, null);
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION", "AUTHOR_QUESTION"));
        when(requests.lockPending(8L, RUN_ID, REQUEST_ID)).thenReturn(pending);
        when(requests.answer(pending.id(), 1L, "ANSWER", "自由填写", null, 9L)).thenReturn(1);
        when(runs.transition(RUN_ID, 4L, "QUEUED", null, null)).thenReturn(1);
        when(requests.findByRequestId(REQUEST_ID)).thenReturn(row("ANSWERED", 2, "QUESTION", "ANSWER", "自由填写"));

        var result = service.respond(8L, RUN_ID, UUID.fromString(REQUEST_ID),
                new BookCreationAuthorRequestReply(1, "ANSWER", "自由填写", null));

        assertEquals("ANSWERED", result.status());

        when(requests.lockPending(8L, RUN_ID, REQUEST_ID)).thenReturn(row("PENDING", 1, "QUESTION", null, null));
        assertThrows(BusinessException.class, () -> service.respond(8L, RUN_ID, UUID.fromString(REQUEST_ID),
                new BookCreationAuthorRequestReply(1, "ANSWER", "自由填写", null, "window")));
        assertThrows(BusinessException.class, () -> service.respond(8L, RUN_ID, UUID.fromString(REQUEST_ID),
                new BookCreationAuthorRequestReply(1, "ANSWER", " ", null)));
    }

    @Test
    void rewriteAuthorizationRejectsOptionIdAndNotesAreOptional() {
        UserStatusContext.set("userId", 9L);
        Row pending = row("PENDING", 1, "REWRITE_AUTHORIZATION", null, null);
        pending = new Row(pending.id(), REQUEST_ID, RUN_ID, null, "DIRECTOR", null, null, null, null, null, null,
                null, null, "REWRITE_AUTHORIZATION", "是否授权重写？", "a".repeat(64), "PENDING", 1, null, null,
                null, null, null, Instant.now(), null, null, true, null);
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION", "REWRITE_AUTHORIZATION"));
        when(requests.lockPending(8L, RUN_ID, REQUEST_ID)).thenReturn(pending);

        assertThrows(BusinessException.class, () -> service.respond(8L, RUN_ID, UUID.fromString(REQUEST_ID),
                new BookCreationAuthorRequestReply(1, "APPROVE", null, null, "window")));
        verify(requests, never()).answer(anyLong(), anyLong(), anyString(), any(), any(), any());
    }

    @Test
    void dialogueMessagesAreMergedIntoReplyAndMarkedDelivered() {
        UserStatusContext.set("userId", 9L);
        Row pending = optionRow("PENDING", 1, OPTIONS, true, null, null, null);
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION", "AUTHOR_QUESTION"));
        when(requests.lockPending(8L, RUN_ID, REQUEST_ID)).thenReturn(pending);
        when(messages.findUndeliveredByRun(RUN_ID)).thenReturn(List.of(
                message(11, "第一条补充"), message(12, "第二条补充")));
        when(requests.answer(pending.id(), 1L, "ANSWER", "补充A\n对话补充：第一条补充\n对话补充：第二条补充",
                "window", 9L)).thenReturn(1);
        when(runs.transition(RUN_ID, 4L, "QUEUED", null, null)).thenReturn(1);
        when(requests.findByRequestId(REQUEST_ID)).thenReturn(optionRow("ANSWERED", 2, OPTIONS, true, "ANSWER",
                "补充A\n对话补充：第一条补充\n对话补充：第二条补充", "window"));

        service.respond(8L, RUN_ID, UUID.fromString(REQUEST_ID),
                new BookCreationAuthorRequestReply(1, "ANSWER", "补充A", null, "window"));

        verify(requests).answer(pending.id(), 1L, "ANSWER", "补充A\n对话补充：第一条补充\n对话补充：第二条补充",
                "window", 9L);
        verify(messages).markDeliveredByRun(RUN_ID);
    }

    @Test
    void replyExceedingMaxLengthAfterMergeIsRejected() {
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION", "AUTHOR_QUESTION"));
        when(requests.lockPending(8L, RUN_ID, REQUEST_ID))
                .thenReturn(optionRow("PENDING", 1, OPTIONS, true, null, null, null));
        when(messages.findUndeliveredByRun(RUN_ID)).thenReturn(List.of(message(11, "长".repeat(1200))));

        assertThrows(BusinessException.class, () -> service.respond(8L, RUN_ID, UUID.fromString(REQUEST_ID),
                new BookCreationAuthorRequestReply(1, "ANSWER", "长".repeat(1200), null, "window")));
        verify(requests, never()).answer(anyLong(), anyLong(), anyString(), any(), any(), any());
    }

    @Test
    void idempotentReplayWithMergedDialogueTextIsAccepted() {
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION", "AUTHOR_QUESTION"));
        when(requests.lockPending(8L, RUN_ID, REQUEST_ID)).thenReturn(optionRow("ANSWERED", 2, OPTIONS, true,
                "ANSWER", "补充A\n对话补充：第一条补充", "window"));

        var result = service.respond(8L, RUN_ID, UUID.fromString(REQUEST_ID),
                new BookCreationAuthorRequestReply(1, "ANSWER", "补充A", null, "window"));

        assertEquals("window", result.replyOptionId());
        verify(requests, never()).answer(anyLong(), anyLong(), anyString(), any(), any(), any());
        verify(messages, never()).markDeliveredByRun(anyLong());
    }

    @Test
    void idempotentReplayWithDifferentOptionIsConflict() {
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION", "AUTHOR_QUESTION"));
        when(requests.lockPending(8L, RUN_ID, REQUEST_ID)).thenReturn(optionRow("ANSWERED", 2, OPTIONS, true,
                "ANSWER", null, "window"));

        BusinessException error = assertThrows(BusinessException.class, () -> service.respond(8L, RUN_ID,
                UUID.fromString(REQUEST_ID), new BookCreationAuthorRequestReply(1, "ANSWER", null, null, "unlock")));

        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), error.getCode());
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
        verify(requests, never()).answer(anyLong(), anyLong(), anyString(), any(), any(), any());
    }

    @Test
    void duplicateAnswerIsIdempotent() {
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION", "AUTHOR_QUESTION"));
        when(requests.lockPending(8L, RUN_ID, REQUEST_ID)).thenReturn(row("ANSWERED", 2, "QUESTION", "ANSWER", "保留"));

        var result = service.respond(8L, RUN_ID, UUID.fromString(REQUEST_ID),
                new BookCreationAuthorRequestReply(1, "ANSWER", "保留", null));

        assertEquals(2, result.version());
        verify(requests, never()).answer(anyLong(), anyLong(), anyString(), any(), any(), any());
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
        when(requests.answer(pending.id(), 1L, "ANSWER", "直接推进", null, 9L)).thenReturn(1);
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
        verify(requests, never()).answer(anyLong(), anyLong(), anyString(), any(), any(), any());
    }

    @Test
    void pendingReplyIsExposedOnceUntilConsumed() {
        when(requests.findAnswered(RUN_ID)).thenReturn(row("ANSWERED", 2, "REWRITE_AUTHORIZATION", "APPROVE", "可以"));

        var reply = service.pendingReply(RUN_ID);

        assertEquals(ReplyType.APPROVE, reply.type());
        assertEquals("可以", reply.text());
        assertNull(reply.optionId());
    }

    @Test
    void pendingReplyCarriesSelectedOptionLabel() {
        when(requests.findAnswered(RUN_ID)).thenReturn(
                optionRow("ANSWERED", 2, OPTIONS, true, "ANSWER", "补充", "window"));

        var reply = service.pendingReply(RUN_ID);

        assertEquals("window", reply.optionId());
        assertEquals("改细节：从窗翻入", reply.optionLabel());
        assertEquals("补充", reply.text());
    }

    @Test
    void directorAskPersistsOptionsIntroAndWritesDirectorMessage() throws Exception {
        var payload = new com.google.gson.JsonObject();
        payload.addProperty("question", "门要不要锁？");
        payload.addProperty("message", "这一句影响后续两章");
        payload.addProperty("allowOther", false);
        payload.add("options", com.google.gson.JsonParser.parseString(OPTIONS));
        var action = askAction(payload);
        when(requests.insert(any())).thenReturn(77L);

        service.createFromDirector(run("RUNNING", null), 99L, 55L, 1, action, "fp");

        ArgumentCaptor<NewRequest> captor = ArgumentCaptor.forClass(NewRequest.class);
        verify(requests).insert(captor.capture());
        assertEquals("这一句影响后续两章", captor.getValue().intro());
        assertEquals(false, captor.getValue().allowOther());
        org.junit.jupiter.api.Assertions.assertTrue(captor.getValue().options().contains("\"window\""));
        ArgumentCaptor<DialogueMessageMapper.NewMessage> msg = ArgumentCaptor.forClass(DialogueMessageMapper.NewMessage.class);
        verify(messages).insert(msg.capture());
        assertEquals("DIRECTOR", msg.getValue().sender());
        assertEquals("这一句影响后续两章", msg.getValue().content());
    }

    @Test
    void directorQuestionNotifiesAuthorWithRequestLink() throws Exception {
        var notifications = mock(com.linpj.novel.create.module.user.service.NotificationService.class);
        service.setNotificationService(notifications);
        var payload = new com.google.gson.JsonObject();
        payload.addProperty("question", "主角动机如何处理？");
        var action = askAction(payload);
        when(requests.insert(any())).thenReturn(77L);

        service.createFromDirector(run("RUNNING", null), 99L, 55L, 1, action, "fp");

        var linkCaptor = ArgumentCaptor.forClass(String.class);
        verify(notifications).notifyBookAuthor(eq(8L), eq("QUESTION"), anyString(), anyString(), linkCaptor.capture());
        assertEquals(true, linkCaptor.getValue().startsWith("/creation/8?authorRequest="), linkCaptor.getValue());
        verify(messages, never()).insert(any());
    }

    @Test
    void createFromChapter_publishesTodoOnlyOnFreshInsert_notIdempotentReplay() {
        var publisher = mock(com.linpj.novel.create.module.creation.bookcreation.run.BookRunEventPublisher.class);
        service.setEventPublisher(publisher);
        var waiting = new com.linpj.novel.create.module.creation.bookcreation.director.BookAgentStrictOutcomes.WaitingAuthorException(
                "主角是否退让？", REQUEST_ID, "WRITER", "node-1", 3);

        when(requests.insert(any())).thenReturn(88L);
        service.createFromChapter(RUN_ID, 55L, "k1", 1, 7L, waiting);
        verify(publisher).publishTodo(RUN_ID, AuthorRequestService.QUESTION, REQUEST_ID, "主角是否退让？");

        org.mockito.Mockito.clearInvocations(publisher);
        when(requests.insert(any())).thenReturn(null);
        when(requests.findByRequestId(REQUEST_ID)).thenReturn(row("PENDING", 1, "QUESTION", null, null));
        service.createFromChapter(RUN_ID, 55L, "k1", 1, 7L, waiting);
        verify(publisher, never()).publishTodo(anyLong(), anyString(), anyString(), anyString());
    }

    private static ValidatedCreationAction askAction(com.google.gson.JsonObject payload) throws Exception {
        var proposal = new com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorDecision(
                com.linpj.novel.create.module.creation.bookcreation.model.BookCreationAction.ASK_AUTHOR,
                null, null, null, 7L, "fp", payload, "理由", List.of());
        // ApprovedAction 构造器私有，用反射按其单参提案构造（sealed 接口不可 mock）
        var ctor = BookCreationActionValidator.ApprovedAction.class.getDeclaredConstructor(
                UUID.class, long.class,
                com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorDecision.class,
                com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ChapterSlot.class);
        ctor.setAccessible(true);
        return ctor.newInstance(UUID.randomUUID(), RUN_ID, proposal, null);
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

    private static Row optionRow(String status, long version, String options, boolean allowOther,
                                 String replyType, String replyText, String replyOptionId) {
        return new Row(1L, REQUEST_ID, RUN_ID, null, "DIRECTOR", null, null, null, null, null, null,
                null, null, "QUESTION", "门要不要锁？", "a".repeat(64), status, version, replyType, replyText,
                null, replyType == null ? null : Instant.now(), null, Instant.now(),
                "这一句影响后续两章", options, allowOther, replyOptionId);
    }

    private static DialogueMessageMapper.Row message(long id, String content) {
        return new DialogueMessageMapper.Row(id, UUID.randomUUID().toString(), RUN_ID, "AUTHOR", content,
                UUID.randomUUID().toString(), 9L, null, Instant.now());
    }
}

