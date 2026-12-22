package com.linpj.novel.create.module.creation.bookcreation.director;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper.NewDecision;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper.Row;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper.Usage;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationAction;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ChapterSlot;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.DecisionRole;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ExecutionIdentity;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.OrdinalRange;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Phase;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Progress;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorDecision;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorTaskParams;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookChapterExecutionService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationActionExecutor;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationActionValidator;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationPolicyResolver;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunRevisionService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeReviewService;
import com.linpj.novel.create.module.creation.bookcreation.plan.PlanProposalService;

public class BookDirectorRoundServiceTest {
    private static final UUID CHAPTER = UUID.fromString("241a5dfa-90dc-4da8-9cfe-70767215da21");
    private static final String FP = "a".repeat(64);
    private static final long RUN_ID = 31;
    private static final long TASK_ID = 71;
    private static final long CHILD_TASK = 72;

    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookDirectorDecisionMapper decisions = mock(BookDirectorDecisionMapper.class);
    private final BookDirectorContextService contexts = mock(BookDirectorContextService.class);
    private final BookChapterExecutionService chapters = mock(BookChapterExecutionService.class);
    private final BookCreationExecution executions = mock(BookCreationExecution.class);
    private final BookRunWakeup wakeup = mock(BookRunWakeup.class);
    private final BookCreationActionValidator validator =
            new BookCreationActionValidator(new BookCreationPolicyResolver(true), runs,
                    mock(com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper.class));
    private final BookRunRevisionService revisions = mock(BookRunRevisionService.class);
    private final AuthorRequestService authorRequests = mock(AuthorRequestService.class);
    private final PlanProposalService planProposals = mock(PlanProposalService.class);
    private final BookDirectorProgressService progress = mock(BookDirectorProgressService.class);
    private final BookVolumeReviewService reviews = mock(BookVolumeReviewService.class);
    private final BookCreationActionExecutor executor =
            new BookCreationActionExecutor(chapters, revisions, authorRequests, runs, reviews);
    private final BookDirectorRoundService rounds = new BookDirectorRoundService(runs, decisions, contexts,
            validator, executor, executions, wakeup, authorRequests, planProposals, progress);

    private final Run run = run();
    private final BookExecutionClaim claim = new BookExecutionClaim(TASK_ID, 5, 12, 1,
            JsonUtil.toJson(new BookDirectorTaskParams(1, 7)), RUN_ID);

    @BeforeEach
    void setUp() {
        when(runs.lock(RUN_ID)).thenReturn(run);
        when(decisions.findByRound(RUN_ID, 1)).thenReturn(null);
        when(decisions.usageOfTask(TASK_ID)).thenReturn(new Usage(10, 20, 30));
        when(decisions.insert(any())).thenReturn(99L);
    }

    @Test
    void generateNextDispatchesTheChapterAndWaitsForIt() {
        var context = context(new ChapterSlot(CHAPTER, 1, 1), new Progress(Phase.FIRST_TRIAL, false, false, false));
        when(contexts.assemble(run, claim, null)).thenReturn(context);
        when(chapters.dispatch(RUN_ID, CHAPTER, 1)).thenReturn(CHILD_TASK);
        when(runs.markRunning(RUN_ID, CHAPTER.toString(), CHILD_TASK)).thenReturn(1);
        when(runs.transition(RUN_ID, 4L, "RUNNING", "WAITING_CHILD", null)).thenReturn(1);

        var outcome = rounds.commit(claim, decision(BookCreationAction.GENERATE_NEXT, CHAPTER, null, null, null));

        assertEquals("DISPATCHED", outcome.status());
        assertEquals(CHILD_TASK, outcome.childTaskId());
        verify(chapters).dispatch(RUN_ID, CHAPTER, 1);
        verify(runs).markRunning(RUN_ID, CHAPTER.toString(), CHILD_TASK);
    }

    @Test
    void finishMarksTheRangeReady() {
        var context = context(null, new Progress(Phase.RANGE_COMPLETE, true, true, false));
        when(contexts.assemble(run, claim, null)).thenReturn(context);
        when(runs.transition(RUN_ID, 4L, "READY", null, null)).thenReturn(1);

        var outcome = rounds.commit(claim, decision(BookCreationAction.FINISH, null, new OrdinalRange(1, 1), null, null));

        assertEquals("FINISH_VERIFIED", outcome.status());
        assertNull(outcome.childTaskId());
        verify(runs).transition(RUN_ID, 4L, "READY", null, null);
    }

    @Test
    void refineAppliesTheCardRevisionAndStartsTheNextRound() {
        var patch = JsonParser.parseString("{\"objective\":\"更聚焦的目标\"}").getAsJsonObject();
        var context = context(new ChapterSlot(CHAPTER, 1, 1), new Progress(Phase.FIRST_TRIAL, false, false, false));
        when(contexts.assemble(run, claim, null)).thenReturn(context);
        when(chapters.refineCard(RUN_ID, CHAPTER, patch)).thenReturn(2);
        when(runs.bumpBlackboard(RUN_ID)).thenReturn(1);
        when(runs.transition(RUN_ID, 4L, "QUEUED", null, null)).thenReturn(1);

        var outcome = rounds.commit(claim, decision(BookCreationAction.REFINE_CHAPTER, CHAPTER, null, null, patch));

        assertEquals("APPLIED", outcome.status());
        verify(chapters).refineCard(RUN_ID, CHAPTER, patch);
        verify(runs).bumpBlackboard(RUN_ID);
        verify(wakeup).afterTransition(RUN_ID, 5L);
    }

    @Test
    void rewriteParksForAuthorAuthorization() {
        assertParked(BookCreationAction.REWRITE_CHAPTER, "REWRITE_AUTHORIZATION",
                decision(BookCreationAction.REWRITE_CHAPTER, CHAPTER, null, 2,
                        JsonParser.parseString("{\"feedback\":\"加强冲突\"}").getAsJsonObject()));
    }

    @Test
    void approvedRewriteIsExecutedOnceAndReturnsToTheNextRound() {
        var context = context(new ChapterSlot(CHAPTER, 1, 1), new Progress(Phase.FIRST_TRIAL, false, false, false));
        when(contexts.assemble(run, claim, null)).thenReturn(context);
        when(runs.chapters(RUN_ID)).thenReturn(List.of(new BookCreationRunMapper.Chapter(CHAPTER.toString(), 1,
                "READY", 2, 71L, "COMPLETED", null, 19L, 17L, "候选正文", true, 1600)));
        when(authorRequests.approvedRewrite(RUN_ID, CHAPTER.toString(), 19L)).thenReturn(true);
        when(runs.bumpBlackboard(RUN_ID)).thenReturn(1);
        when(runs.transition(RUN_ID, 4L, "QUEUED", null, null)).thenReturn(1);

        var outcome = rounds.commit(claim, decision(BookCreationAction.REWRITE_CHAPTER, CHAPTER, null, 2,
                JsonParser.parseString("{\"feedback\":\"加强冲突\"}").getAsJsonObject()));

        assertEquals("APPLIED", outcome.status());
        verify(revisions).rewriteForDirector(run, CHAPTER.toString(), 19L, "加强冲突");
        verify(wakeup).afterTransition(RUN_ID, 5L);
    }

    @Test
    void reviewRangeDispatchesTheReviewTaskAndWaitsForIt() {
        var context = context(null, new Progress(Phase.RANGE_COMPLETE, true, true, false));
        when(contexts.assemble(run, claim, null)).thenReturn(context);
        when(runs.chapters(RUN_ID)).thenReturn(List.of(new BookCreationRunMapper.Chapter(CHAPTER.toString(), 1,
                "READY", 1, 71L, "COMPLETED", null, 19L, 17L, "候选正文", true, 1600)));
        when(reviews.createForDirector(eq(run), eq(new OrdinalRange(1, 1)), anyString()))
                .thenReturn(new BookVolumeReviewService.CreateResult(null, 88L, false));
        when(runs.transition(RUN_ID, 4L, "RUNNING", "WAITING_CHILD", null)).thenReturn(1);

        var outcome = rounds.commit(claim,
                decision(BookCreationAction.REVIEW_RANGE, null, new OrdinalRange(1, 1), null, null));

        assertEquals("DISPATCHED", outcome.status());
        assertEquals(88L, outcome.childTaskId());
        verify(reviews).createForDirector(eq(run), eq(new OrdinalRange(1, 1)), anyString());
        verify(runs).transition(RUN_ID, 4L, "RUNNING", "WAITING_CHILD", null);
    }

    @Test
    void proposalParksForPlanChangeAdjudication() {
        assertParked(BookCreationAction.PROPOSE_PLAN_CHANGE, "PLAN_CHANGE",
                decision(BookCreationAction.PROPOSE_PLAN_CHANGE, null, null, null,
                        JsonParser.parseString("{\"diff\":{\"targetWords\":2400}}").getAsJsonObject()));
    }

    @Test
    void askAuthorParksForAnAnswer() {
        assertParked(BookCreationAction.ASK_AUTHOR, "AUTHOR_QUESTION",
                decision(BookCreationAction.ASK_AUTHOR, null, null, null,
                        JsonParser.parseString("{\"question\":\"是否保留该角色？\"}").getAsJsonObject()));
    }

    @Test
    void retryableFailureWithoutBreakerQueuesOneMoreRound() {
        when(executions.fail(TASK_ID, CreationTaskKind.BOOK_DIRECTOR, 1L, "模型响应无效", "RESPONSE"))
                .thenReturn(true);
        when(progress.violation(RUN_ID)).thenReturn(null);
        when(runs.transition(RUN_ID, 4L, "QUEUED", null, null)).thenReturn(1);

        rounds.markFailure(claim, "模型响应无效", true);

        verify(wakeup).afterTransition(RUN_ID, 5L);
    }

    @Test
    void secondConsecutiveFailureStopsTheRun() {
        when(executions.fail(TASK_ID, CreationTaskKind.BOOK_DIRECTOR, 1L, "模型响应无效", "RESPONSE"))
                .thenReturn(true);
        when(progress.violation(RUN_ID)).thenReturn("连续失败 2 次，已转待处理");
        when(runs.transition(RUN_ID, 4L, "NEEDS_ATTENTION", null, "连续失败 2 次，已转待处理")).thenReturn(1);

        rounds.markFailure(claim, "模型响应无效", true);

        verify(runs).transition(RUN_ID, 4L, "NEEDS_ATTENTION", null, "连续失败 2 次，已转待处理");
        verify(wakeup, never()).afterTransition(anyLong(), anyLong());
    }

    @Test
    void nonRetryableFailureStopsImmediately() {
        when(executions.fail(TASK_ID, CreationTaskKind.BOOK_DIRECTOR, 1L, "模型鉴权失败", "RESPONSE"))
                .thenReturn(true);
        when(progress.violation(RUN_ID)).thenReturn(null);
        when(runs.transition(RUN_ID, 4L, "NEEDS_ATTENTION", null, "模型鉴权失败")).thenReturn(1);

        rounds.markFailure(claim, "模型鉴权失败", false);

        verify(runs).transition(RUN_ID, 4L, "NEEDS_ATTENTION", null, "模型鉴权失败");
    }

    @Test
    void staleBasisIsAuditedAsObsoleteWithoutDispatch() {
        var context = context(new ChapterSlot(CHAPTER, 1, 1), new Progress(Phase.FIRST_TRIAL, false, false, false));
        when(contexts.assemble(run, claim, null)).thenReturn(context);
        when(runs.transition(RUN_ID, 4L, "QUEUED", null, null)).thenReturn(1);
        var stale = new BookDirectorDecision(BookCreationAction.GENERATE_NEXT, CHAPTER, null, null, 6, FP,
                null, "依据已变", List.of());

        var outcome = rounds.commit(claim, stale);

        assertEquals("OBSOLETE", outcome.status());
        var captor = ArgumentCaptor.forClass(NewDecision.class);
        verify(decisions).insert(captor.capture());
        assertEquals("OBSOLETE", captor.getValue().status());
        verify(chapters, never()).dispatch(anyLong(), any(), org.mockito.ArgumentMatchers.anyInt());
        verify(wakeup).afterTransition(RUN_ID, 5L);
    }

    @Test
    void redeliveredRoundReturnsTheExistingDecisionWithoutRelocking() {
        when(decisions.findByRound(RUN_ID, 1)).thenReturn(new Row(99, RUN_ID, 1, TASK_ID, UUID.randomUUID().toString(),
                "GENERATE_NEXT", CHAPTER.toString(), null, null, null, "理由", "[]", null, FP, 7,
                "DISPATCHED", CHILD_TASK, 10L, 20L, 30L, null, Instant.now()));

        var outcome = rounds.commit(claim, decision(BookCreationAction.GENERATE_NEXT, CHAPTER, null, null, null));

        assertEquals(99, outcome.decisionId());
        verify(runs, never()).lock(anyLong());
        verifyNoInteractions(chapters, executions);
    }

    @Test
    void rejectedActionConsumesTheRoundAndStopsTheRun() {
        var context = context(new ChapterSlot(CHAPTER, 1, 1), new Progress(Phase.FIRST_TRIAL, false, false, false));
        when(contexts.assemble(run, claim, null)).thenReturn(context);
        when(executions.fail(eq(TASK_ID), any(), eq(1L), anyString(), eq("RESPONSE"))).thenReturn(true);
        when(runs.transition(RUN_ID, 4L, "NEEDS_ATTENTION", null, "目标章节尚不可派发")).thenReturn(1);
        var wrong = decision(BookCreationAction.GENERATE_NEXT, UUID.randomUUID(), null, null, null);

        var outcome = rounds.commit(claim, wrong);

        assertEquals("REJECTED", outcome.status());
        verify(chapters, never()).dispatch(anyLong(), any(), org.mockito.ArgumentMatchers.anyInt());
    }

    private void assertParked(BookCreationAction action, String reason, BookDirectorDecision proposal) {
        var context = context(new ChapterSlot(CHAPTER, 1, 1), new Progress(Phase.FIRST_TRIAL, false, false, false));
        when(contexts.assemble(run, claim, null)).thenReturn(context);
        when(runs.transition(RUN_ID, 4L, "WAITING_CONFIRMATION", reason, null)).thenReturn(1);

        var outcome = rounds.commit(claim, proposal);

        assertEquals("WAITING_CONFIRMATION", outcome.status());
        verify(runs).transition(RUN_ID, 4L, "WAITING_CONFIRMATION", reason, null);
        if (action == BookCreationAction.PROPOSE_PLAN_CHANGE) {
            verify(planProposals).createFromDirector(eq(run), eq(99L), eq(1), any(), eq("导演理由"));
        } else if (action == BookCreationAction.REWRITE_CHAPTER || action == BookCreationAction.ASK_AUTHOR) {
            verify(authorRequests).createFromDirector(eq(run), eq(99L), eq(TASK_ID), eq(1), any(), eq(FP));
        } else {
            verify(authorRequests, never()).createFromDirector(any(), anyLong(), anyLong(), anyInt(), any(), any());
            verify(planProposals, never()).createFromDirector(any(), anyLong(), anyInt(), any(), any());
        }
    }

    private static BookDirectorDecision decision(BookCreationAction action, UUID target, OrdinalRange range,
                                                 Integer candidateRevision, JsonObject payload) {
        return new BookDirectorDecision(action, target, range, candidateRevision, 7, FP, payload, "导演理由",
                List.of());
    }

    private static BookCreationDecisionContext context(ChapterSlot slot, Progress progress) {
        var policy = new BookCreationPolicyResolver(true)
                .resolveForNewRun(BookExecutionMode.AUTONOMOUS, CreationMode.STANDARD);
        var identity = new ExecutionIdentity(TASK_ID, RUN_ID, CreationTaskKind.BOOK_DIRECTOR, 1);
        return new BookCreationDecisionContext(5, RUN_ID, identity, DecisionRole.DIRECTOR, policy, 2, null, 7, FP,
                new OrdinalRange(1, 1), slot, progress, 5_000L, null, null);
    }

    private static Run run() {
        return new Run(RUN_ID, 5, 12, 3, null, "AUTONOMOUS", "STANDARD", 1, 1, "{}", "{}", "RUNNING", 4L,
                true, true, "DECIDING", null, "create-fingerprint", null, 7L);
    }
}
