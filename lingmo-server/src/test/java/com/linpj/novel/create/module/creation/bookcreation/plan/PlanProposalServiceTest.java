package com.linpj.novel.create.module.creation.bookcreation.plan;

import com.linpj.novel.create.module.creation.mapper.AuthorRequestMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookPlanMapper;
import com.linpj.novel.create.module.creation.mapper.DialogueMessageMapper;
import com.linpj.novel.create.module.creation.mapper.PlanProposalMapper;
import com.linpj.novel.create.module.creation.mapper.PlanProposalMapper.Row;
import com.linpj.novel.create.module.creation.pojo.BookCreationProposalResolveRequest;
import com.linpj.novel.create.module.creation.bookcreation.model.BookRunPolicy;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunVo;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationPolicyResolver;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationRunService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;

public class PlanProposalServiceTest {
    private static final String PROPOSAL_ID = "f0c6b43b-14e1-4b05-8a99-1817d479bb68";
    private static final long RUN_ID = 31;

    private final PlanProposalMapper proposals = mock(PlanProposalMapper.class);
    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookPlanMapper plans = mock(BookPlanMapper.class);
    private final BookCreationRunService runService = mock(BookCreationRunService.class);
    private final BookRunWakeup wakeup = mock(BookRunWakeup.class);
    private final DialogueService dialogue = mock(DialogueService.class);
    private final PlanProposalService service = new PlanProposalService(proposals, runs, plans, runService, wakeup,
            dialogue);

    @Test
    void rejectionKeepsThePlanAndQueuesTheNextRound() {
        Run run = run("WAITING_CONFIRMATION", "PLAN_CHANGE", 4);
        Row pending = row("PENDING", 1, "{}", null, null);
        when(plans.lockBook(8L)).thenReturn(8L);
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run);
        when(proposals.lockPending(8L, RUN_ID, PROPOSAL_ID)).thenReturn(pending);
        when(dialogue.mergeUndelivered(RUN_ID, "不改")).thenReturn("不改");
        when(proposals.resolve(pending.id(), 1L, "REJECTED", null, null, null, "不改")).thenReturn(1);
        when(runs.transition(RUN_ID, 4L, "QUEUED", null, null)).thenReturn(1);
        when(proposals.findByProposalId(PROPOSAL_ID)).thenReturn(row("REJECTED", 2, "{}", null, null));

        var result = service.resolve(8L, RUN_ID, UUID.fromString(PROPOSAL_ID),
                new BookCreationProposalResolveRequest(1, false, "不改"));

        assertEquals("REJECTED", result.status());
        verify(runs).transition(RUN_ID, 4L, "QUEUED", null, null);
        verify(wakeup).afterTransition(RUN_ID, 5L);
        verify(dialogue).writeDeliveredAuthorMessage(RUN_ID, "不改", null);
        verify(runService, never()).create(anyLong(), any());
    }

    @Test
    void acceptanceDerivesAConfirmedPlanAndCreatesTheSuccessor() {
        Run waiting = run("WAITING_CONFIRMATION", "PLAN_CHANGE", 4);
        Run paused = run("PAUSED", "PLAN_CHANGE", 5);
        Row pending = row("PENDING", 1, """
                {"chapters":[
                  {"title":"新题一","objective":"目标一","plotTurn":"转折一","targetWords":1800,"storyTime":"第一天"},
                  {"title":"新题二","objective":"目标二","plotTurn":"转折二","targetWords":1800,"storyTime":"第二天"},
                  {"title":"新题三","objective":"目标三","plotTurn":"转折三","targetWords":1800,"storyTime":"第三天"}]}""",
                null, null);
        when(plans.lockBook(8L)).thenReturn(8L);
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(waiting, waiting, paused);
        when(proposals.lockPending(8L, RUN_ID, PROPOSAL_ID)).thenReturn(pending);
        var base = new BookPlanRow(12L, 8L, 1, 3L, null, "CONFIRMED",
                "{\"lockedConstraints\":[]}", "{\"mainPlot\":\"旧主线\"}", "[]", null,
                "{\"prefix\":[],\"startOrdinal\":1}", java.time.Instant.now());
        when(plans.lock(8L, 12L)).thenReturn(base);
        when(plans.insert(8L, 12L, base.intent(), base.continuation())).thenReturn(13L);
        when(plans.saveDraft(13L, 1L, "GENERATING", base.outline())).thenReturn(1);
        when(plans.copyCards(12L, 13L)).thenReturn(1);
        when(plans.card(12L, 1)).thenReturn(null);
        when(plans.deleteCardsFrom(13L, 1)).thenReturn(1);
        when(plans.insertCard(eq(13L), anyString(), anyInt(), eq(1800), anyString())).thenReturn(1);
        when(plans.confirm(13L, 2L, base.continuation())).thenReturn(1);
        when(runs.transition(RUN_ID, 4L, "PAUSED", "PLAN_CHANGE", null)).thenReturn(1);
        when(runService.create(eq(8L), any())).thenReturn(successor());
        when(dialogue.mergeUndelivered(RUN_ID, "同意")).thenReturn("同意");
        when(proposals.resolve(pending.id(), 1L, "ACCEPTED", null, 13L, 32L, "同意")).thenReturn(1);
        when(proposals.findByProposalId(PROPOSAL_ID)).thenReturn(row("ACCEPTED", 2, "{}", 13L, 32L));

        var result = service.resolve(8L, RUN_ID, UUID.fromString(PROPOSAL_ID),
                new BookCreationProposalResolveRequest(1, true, "同意"));

        assertEquals("ACCEPTED", result.status());
        assertEquals(32L, result.successorRunId());
        verify(plans).insertCard(eq(13L), anyString(), eq(1), eq(1800), anyString());
        verify(runService).create(eq(8L), any());
        verify(dialogue).writeDeliveredAuthorMessage(RUN_ID, "同意", null);
    }

    /** 用真实 DialogueService（mock 消息表）验证：裁定备注与未投递对话消息合并落库。 */
    private PlanProposalService serviceWithRealDialogue(DialogueMessageMapper messages) {
        var real = new DialogueService(runs, mock(AuthorRequestMapper.class), proposals, messages);
        return new PlanProposalService(proposals, runs, plans, runService, wakeup, real);
    }

    private static DialogueMessageMapper.Row msg(long id, String content) {
        return new DialogueMessageMapper.Row(id, UUID.randomUUID().toString(), RUN_ID, "AUTHOR", content,
                UUID.randomUUID().toString(), 9L, null, Instant.now());
    }

    @Test
    void rejectionMergesUndeliveredDialogueMessagesIntoResolutionNote() {
        DialogueMessageMapper messages = mock(DialogueMessageMapper.class);
        when(messages.findUndeliveredByRun(RUN_ID)).thenReturn(List.of(msg(11, "先别改第3章")));
        when(messages.markDeliveredByRun(RUN_ID)).thenReturn(1);
        Run run = run("WAITING_CONFIRMATION", "PLAN_CHANGE", 4);
        Row pending = row("PENDING", 1, "{}", null, null);
        when(plans.lockBook(8L)).thenReturn(8L);
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run);
        when(proposals.lockPending(8L, RUN_ID, PROPOSAL_ID)).thenReturn(pending);
        when(proposals.resolve(pending.id(), 1L, "REJECTED", null, null, null,
                "不改\n对话补充：先别改第3章")).thenReturn(1);
        when(runs.transition(RUN_ID, 4L, "QUEUED", null, null)).thenReturn(1);
        when(proposals.findByProposalId(PROPOSAL_ID)).thenReturn(row("REJECTED", 2, "{}", null, null));

        var result = serviceWithRealDialogue(messages).resolve(8L, RUN_ID, UUID.fromString(PROPOSAL_ID),
                new BookCreationProposalResolveRequest(1, false, "不改"));

        assertEquals("REJECTED", result.status());
        verify(messages).markDeliveredByRun(RUN_ID);
        // 时间线只写直接备注原文，不重复写入合并文本
        var captor = org.mockito.ArgumentCaptor.forClass(DialogueMessageMapper.NewMessage.class);
        verify(messages).insert(captor.capture());
        assertEquals("不改", captor.getValue().content());
    }

    @Test
    void rejectionWithOnlyUndeliveredMessagesUsesThemAsResolutionNote() {
        DialogueMessageMapper messages = mock(DialogueMessageMapper.class);
        when(messages.findUndeliveredByRun(RUN_ID)).thenReturn(List.of(msg(11, "只有消息")));
        when(messages.markDeliveredByRun(RUN_ID)).thenReturn(1);
        Run run = run("WAITING_CONFIRMATION", "PLAN_CHANGE", 4);
        Row pending = row("PENDING", 1, "{}", null, null);
        when(plans.lockBook(8L)).thenReturn(8L);
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run);
        when(proposals.lockPending(8L, RUN_ID, PROPOSAL_ID)).thenReturn(pending);
        when(proposals.resolve(pending.id(), 1L, "REJECTED", null, null, null,
                "对话补充：只有消息")).thenReturn(1);
        when(runs.transition(RUN_ID, 4L, "QUEUED", null, null)).thenReturn(1);
        when(proposals.findByProposalId(PROPOSAL_ID)).thenReturn(row("REJECTED", 2, "{}", null, null));

        var result = serviceWithRealDialogue(messages).resolve(8L, RUN_ID, UUID.fromString(PROPOSAL_ID),
                new BookCreationProposalResolveRequest(1, false, null));

        assertEquals("REJECTED", result.status());
        verify(messages).markDeliveredByRun(RUN_ID);
        verify(messages, never()).insert(any());
    }

    @Test
    void mergedResolutionNoteExceedingMaxLengthIsRejectedBeforeAnyWrite() {
        DialogueMessageMapper messages = mock(DialogueMessageMapper.class);
        when(messages.findUndeliveredByRun(RUN_ID)).thenReturn(List.of(msg(11, "长".repeat(1200))));
        when(messages.markDeliveredByRun(RUN_ID)).thenReturn(1);
        Run run = run("WAITING_CONFIRMATION", "PLAN_CHANGE", 4);
        Row pending = row("PENDING", 1, "{}", null, null);
        when(plans.lockBook(8L)).thenReturn(8L);
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run);
        when(proposals.lockPending(8L, RUN_ID, PROPOSAL_ID)).thenReturn(pending);

        var svc = serviceWithRealDialogue(messages);
        assertThrows(com.linpj.novel.create.common.exception.BusinessException.class,
                () -> svc.resolve(8L, RUN_ID, UUID.fromString(PROPOSAL_ID),
                        new BookCreationProposalResolveRequest(1, false, "长".repeat(1200))));
        verify(proposals, never()).resolve(anyLong(), anyLong(), anyString(), any(), any(), any(), any());
    }

    @Test
    void staleProposalVersionIsRejected() {
        when(plans.lockBook(8L)).thenReturn(8L);
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION", "PLAN_CHANGE", 4));
        when(proposals.lockPending(8L, RUN_ID, PROPOSAL_ID)).thenReturn(row("PENDING", 2, "{}", null, null));

        org.junit.jupiter.api.Assertions.assertThrows(com.linpj.novel.create.common.exception.BusinessException.class,
                () -> service.resolve(8L, RUN_ID, UUID.fromString(PROPOSAL_ID),
                        new BookCreationProposalResolveRequest(1, true, null)));
        verify(proposals, never()).resolve(anyLong(), anyLong(), anyString(), any(), any(), any(), any());
    }

    private static Run run(String status, String wait, long version) {
        return new Run(RUN_ID, 8, 12, 3, null, "AUTONOMOUS", "STANDARD", 1, 3, "{}", "{}", status, version,
                true, true, wait, null, "fingerprint", null, 7L);
    }

    private static Row row(String status, long version, String diff, Long successorPlan, Long successorRun) {
        return new Row(1L, PROPOSAL_ID, RUN_ID, null, 12L, 3L, diff, "理由", null, status, version, null,
                "PENDING".equals(status) ? null : Instant.now(), successorPlan, successorRun, Instant.now());
    }

    private static BookCreationRunVo.Summary successor() {
        BookRunPolicy policy = new BookCreationPolicyResolver(true)
                .resolveForNewRun(BookExecutionMode.AUTONOMOUS, CreationMode.STANDARD);
        return new BookCreationRunVo.Summary(32L, 8L, 13L, 4L, RUN_ID, 1L, 1, 3, "QUEUED", false, true,
                null, null, policy, List.of("pause"), null);
    }
}
