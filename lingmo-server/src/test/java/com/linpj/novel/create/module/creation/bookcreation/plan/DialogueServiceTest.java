package com.linpj.novel.create.module.creation.bookcreation.plan;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.mapper.AuthorRequestMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.DialogueMessageMapper;
import com.linpj.novel.create.module.creation.mapper.PlanProposalMapper;
import com.linpj.novel.create.module.creation.pojo.BookCreationDialogueMessageRequest;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DialogueServiceTest {
    private static final long BOOK_ID = 8L;
    private static final long RUN_ID = 31L;
    private static final String REQUEST_ID = "a0c6b43b-14e1-4b05-8a99-1817d479bb68";
    private static final String PROPOSAL_ID = "f0c6b43b-14e1-4b05-8a99-1817d479bb68";

    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final AuthorRequestMapper requests = mock(AuthorRequestMapper.class);
    private final PlanProposalMapper proposals = mock(PlanProposalMapper.class);
    private final DialogueMessageMapper messages = mock(DialogueMessageMapper.class);
    private final DialogueService service = new DialogueService(runs, requests, proposals, messages);

    @Test
    void timelineMergesMessagesRequestsProposalsByCreatedAt() {
        Instant base = Instant.parse("2026-12-18T10:00:00Z");
        when(runs.find(BOOK_ID, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION"));
        when(messages.listByRun(RUN_ID, 10)).thenReturn(List.of(message(3, "DIRECTOR", "开场", base.plusSeconds(3))));
        when(requests.listByRun(RUN_ID, 10)).thenReturn(List.of(requestRow(base.plusSeconds(1))));
        when(proposals.listByRun(RUN_ID, 10)).thenReturn(List.of(proposalRow(base.plusSeconds(2))));
        when(requests.findPending(RUN_ID)).thenReturn(requestRow(base.plusSeconds(1), "PENDING"));
        when(proposals.findPending(RUN_ID)).thenReturn(null);

        var dialogue = service.get(BOOK_ID, RUN_ID, 10);

        assertEquals(3, dialogue.items().size());
        assertEquals(DialogueService.AUTHOR_REQUEST, dialogue.items().get(0).kind());
        assertEquals(DialogueService.PLAN_PROPOSAL, dialogue.items().get(1).kind());
        assertEquals(DialogueService.MESSAGE, dialogue.items().get(2).kind());
        assertEquals("msg-3", dialogue.items().get(2).id());
        assertEquals("开场", dialogue.items().get(2).content());
        assertEquals(REQUEST_ID, dialogue.pendingRequest().requestId());
    }

    @Test
    void postMessageRequiresPendingCardAndWaitingRun() {
        when(runs.find(BOOK_ID, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION"));
        when(requests.findPending(RUN_ID)).thenReturn(null);
        when(proposals.findPending(RUN_ID)).thenReturn(null);

        BusinessException error = assertThrows(BusinessException.class, () -> service.postMessage(BOOK_ID, RUN_ID,
                new BookCreationDialogueMessageRequest("能把门改成虚掩吗", UUID.randomUUID())));

        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), error.getCode());
        verify(messages, never()).insert(any());
    }

    @Test
    void postMessageWhileRunNotWaitingIsConflictEvenWithStaleCard() {
        when(runs.find(BOOK_ID, RUN_ID)).thenReturn(run("RUNNING"));
        when(requests.findPending(RUN_ID)).thenReturn(requestRow(Instant.now(), "PENDING"));

        assertThrows(BusinessException.class, () -> service.postMessage(BOOK_ID, RUN_ID,
                new BookCreationDialogueMessageRequest("补充", UUID.randomUUID())));
        verify(messages, never()).insert(any());
    }

    @Test
    void repeatedClientMessageIdReturnsExistingMessageWithoutInserting() {
        UUID clientId = UUID.randomUUID();
        var existing = new DialogueMessageMapper.Row(9L, UUID.randomUUID().toString(), RUN_ID, "AUTHOR", "补充",
                clientId.toString(), 1L, null, Instant.now());
        when(runs.find(BOOK_ID, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION"));
        when(messages.findByClientMessageId(RUN_ID, clientId.toString())).thenReturn(existing);

        var vo = service.postMessage(BOOK_ID, RUN_ID, new BookCreationDialogueMessageRequest("补充", clientId));

        assertEquals(9L, vo.id());
        assertEquals("补充", vo.content());
        verify(messages, never()).insert(any());
    }

    @Test
    void postMessageDuringPendingCardPersistsUndeliveredAuthorMessage() {
        UUID clientId = UUID.randomUUID();
        when(runs.find(BOOK_ID, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION"));
        when(requests.findPending(RUN_ID)).thenReturn(requestRow(Instant.now(), "PENDING"));
        when(messages.findByClientMessageId(RUN_ID, clientId.toString())).thenReturn(null);
        when(messages.insert(any())).thenReturn(21L);
        when(messages.findByMessageId(anyString())).thenReturn(new DialogueMessageMapper.Row(21L, "m-1", RUN_ID,
                "AUTHOR", "能把门改成虚掩吗", clientId.toString(), null, null, Instant.now()));

        var vo = service.postMessage(BOOK_ID, RUN_ID,
                new BookCreationDialogueMessageRequest("能把门改成虚掩吗", clientId));

        assertEquals(21L, vo.id());
        assertEquals("AUTHOR", vo.sender());
        assertEquals("能把门改成虚掩吗", vo.content());
        var captor = org.mockito.ArgumentCaptor.forClass(DialogueMessageMapper.NewMessage.class);
        verify(messages).insert(captor.capture());
        assertEquals(clientId.toString(), captor.getValue().clientMessageId());
    }

    @Test
    void postMessageValidatesContentAndClientId() {
        assertThrows(BusinessException.class, () -> service.postMessage(BOOK_ID, RUN_ID,
                new BookCreationDialogueMessageRequest("  ", UUID.randomUUID())));
        assertThrows(BusinessException.class, () -> service.postMessage(BOOK_ID, RUN_ID,
                new BookCreationDialogueMessageRequest("长".repeat(2001), UUID.randomUUID())));
        assertThrows(BusinessException.class, () -> service.postMessage(BOOK_ID, RUN_ID,
                new BookCreationDialogueMessageRequest("补充", null)));
        verify(messages, never()).insert(any());
    }

    @Test
    void getRejectsUnknownRun() {
        when(runs.find(BOOK_ID, RUN_ID)).thenReturn(null);
        BusinessException error = assertThrows(BusinessException.class, () -> service.get(BOOK_ID, RUN_ID, 10));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), error.getCode());
    }

    private static BookCreationRunMapper.Run run(String status) {
        return new BookCreationRunMapper.Run(RUN_ID, BOOK_ID, 12L, 3L, null, "AUTONOMOUS", "STANDARD", 1, 3,
                "{}", "{}", status, 4L, true, true, "AUTHOR_QUESTION", null, "fingerprint", null, 7L);
    }

    private static DialogueMessageMapper.Row message(long id, String sender, String content, Instant createdAt) {
        return new DialogueMessageMapper.Row(id, UUID.randomUUID().toString(), RUN_ID, sender, content,
                null, null, null, createdAt);
    }

    private static AuthorRequestMapper.Row requestRow(Instant createdAt) {
        return requestRow(createdAt, "ANSWERED");
    }

    private static AuthorRequestMapper.Row requestRow(Instant createdAt, String status) {
        return new AuthorRequestMapper.Row(1L, REQUEST_ID, RUN_ID, null, "DIRECTOR", null, null, null, null,
                null, null, null, null, "QUESTION", "问题", "a".repeat(64), status, 1, null, null, null, null,
                null, createdAt);
    }

    private static PlanProposalMapper.Row proposalRow(Instant createdAt) {
        return new PlanProposalMapper.Row(2L, PROPOSAL_ID, RUN_ID, null, 12L, 3L, "{}", "理由", null,
                "PENDING", 1, null, null, null, null, createdAt);
    }
}

