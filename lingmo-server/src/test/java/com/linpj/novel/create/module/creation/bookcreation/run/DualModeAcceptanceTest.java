package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.common.config.properties.BookDirectorProperties;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Chapter;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper;
import com.linpj.novel.create.module.creation.mapper.BookModelCallMapper;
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
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestServiceTest;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookChapterExecutionService;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuityService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookDirectorContextService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookDirectorProgressService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookDirectorProgressServiceTest;
import com.linpj.novel.create.module.creation.bookcreation.director.BookDirectorRoundService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookDirectorRoundServiceTest;
import com.linpj.novel.create.module.creation.bookcreation.director.BookDirectorWorkerTest;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeReviewService;
import com.linpj.novel.create.module.creation.bookcreation.plan.PlanProposalService;
import com.linpj.novel.create.module.creation.bookcreation.plan.PlanProposalServiceTest;

/**
 * A7 双模式验收（可复现矩阵；模型与数据库替身）。
 *
 * <p>本类串起真实组件（策略校验器、动作执行器、回合提交、父任务协调器）验证自主模式的一整条
 * 调度链：分配回合 → 导演派发章节 → 子任务结算 → 下一回合 → 导演收口 READY。
 *
 * <p>矩阵其余场景的既有可复现用例：
 * <ul>
 *   <li>恢复/重投去重：{@link BookDirectorRoundServiceTest#redeliveredRoundReturnsTheExistingDecisionWithoutRelocking}、
 *       {@link BookDirectorWorkerTest#redeliveryAfterCommitDoesNotRunASecondRound}；</li>
 *   <li>越权/非法动作：{@link BookDirectorRoundServiceTest#rejectedActionConsumesTheRoundAndStopsTheRun}、
 *       {@link BookDirectorAgentTest#unknownActionFailsStrictlyInsteadOfFallingBack}；</li>
 *   <li>依据过期：{@link BookDirectorRoundServiceTest#staleBasisIsAuditedAsObsoleteWithoutDispatch}；</li>
 *   <li>提案接受/拒绝：{@link PlanProposalServiceTest}；</li>
 *   <li>作者答复/拒绝：{@link AuthorRequestServiceTest}；</li>
 *   <li>模式切换只产生一个后继：{@link BookCreationRunServiceTest#versionedSwitchSealsBeforeCreatingTheSuccessorAndReusesBeforePublishing}；</li>
 *   <li>无进展熔断：{@link BookDirectorProgressServiceTest}、{@link BookRunAdvancerTest#noProgressBreakerStopsBeforeAllocatingAnotherRound}。</li>
 * </ul>
 *
 * <p>对照评审（两模式真实模型各完成一篇中篇并比较质量）需要运行环境与真实模型配额，
 * 不属于本自动化矩阵；本类使用固定模型替身，禁止把固定流程包装成自主模式。
 */
class DualModeAcceptanceTest {
    private static final UUID CHAPTER = UUID.fromString("22dbbe64-7b97-40eb-8488-9e4db9ee451e");
    private static final String FP = "a".repeat(64);
    private static final long RUN_ID = 31;
    private static final long DIRECTOR_TASK_1 = 71;
    private static final long DIRECTOR_TASK_2 = 72;
    private static final long CHAPTER_TASK = 91;

    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookDirectorDecisionMapper decisions = mock(BookDirectorDecisionMapper.class);
    private final BookDirectorContextService contexts = mock(BookDirectorContextService.class);
    private final BookChapterExecutionService chapterExecution = mock(BookChapterExecutionService.class);
    private final BookCreationExecution executions = mock(BookCreationExecution.class);
    private final BookRunWakeup wakeup = mock(BookRunWakeup.class);
    private final AuthorRequestService authorRequests = mock(AuthorRequestService.class);
    private final PlanProposalService planProposals = mock(PlanProposalService.class);
    private final BookDirectorProgressService progress = mock(BookDirectorProgressService.class);
    private final BookRunRevisionService revisions = mock(BookRunRevisionService.class);
    private final BookCreationContextService inputs = mock(BookCreationContextService.class);
    private final BookContinuityService continuity = mock(BookContinuityService.class);
    private final com.linpj.novel.create.module.creation.mapper.BookSettlementMapper settlements =
            mock(com.linpj.novel.create.module.creation.mapper.BookSettlementMapper.class);
    private final BookDirectorProperties properties = new BookDirectorProperties();
    private final BookCreationPolicyResolver enabled = new BookCreationPolicyResolver(true);
    private final BookVolumeReviewService reviews = mock(BookVolumeReviewService.class);
    private final BookCreationActionValidator validator = new BookCreationActionValidator(enabled, runs,
            mock(com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper.class));
    private final BookCreationActionExecutor executor =
            new BookCreationActionExecutor(chapterExecution, revisions, authorRequests, runs, reviews);
    private final BookDirectorRoundService rounds = new BookDirectorRoundService(runs, decisions, contexts,
            validator, executor, executions, wakeup, authorRequests, planProposals, progress);
    private final BookRunAdvancer advancer = new BookRunAdvancer(runs, new WorkflowStrategy(), validator, executor,
            enabled, wakeup, inputs, continuity, executions, contexts, properties, progress, settlements, reviews);

    private final BookExecutionClaim firstClaim = new BookExecutionClaim(DIRECTOR_TASK_1, 5, 12, 1,
            JsonUtil.toJson(new BookDirectorTaskParams(1, 7)), RUN_ID);
    private final BookExecutionClaim secondClaim = new BookExecutionClaim(DIRECTOR_TASK_2, 5, 12, 2,
            JsonUtil.toJson(new BookDirectorTaskParams(2, 7)), RUN_ID);

    @Test
    void autonomousModeRunsDirectorRoundsFromDispatchToFinish() {
        Run queued = run("QUEUED", 4, null);
        Run deciding = run("RUNNING", 5, "DECIDING");
        Run waitingChild = run("RUNNING", 6, "WAITING_CHILD");
        Run queuedAgain = run("QUEUED", 7, null);
        Run decidingAgain = run("RUNNING", 8, "DECIDING");
        when(runs.lock(RUN_ID)).thenReturn(queued, deciding, waitingChild, queuedAgain, decidingAgain);

        Chapter pending = new Chapter(CHAPTER.toString(), 1, "PENDING", 0, null, null, null, null, null, null, false, 1600);
        Chapter runningChild = new Chapter(CHAPTER.toString(), 1, "RUNNING", 1, CHAPTER_TASK, "COMPLETED", null,
                19L, 17L, "候选正文", true, 1600);
        Chapter ready = new Chapter(CHAPTER.toString(), 1, "READY", 1, CHAPTER_TASK, "COMPLETED", null, 19L, 17L,
                "候选正文", true, 1600);
        when(runs.chapters(RUN_ID)).thenReturn(List.of(pending), List.of(runningChild), List.of(ready));

        // 回合分配：两拍各自预留一个 BOOK_DIRECTOR 执行任务
        when(progress.violation(RUN_ID)).thenReturn(null);
        when(contexts.roundAllowed(eq(RUN_ID), nullable(String.class), anyInt(), anyInt())).thenReturn(true);
        when(contexts.nextRound(RUN_ID)).thenReturn(1, 2);
        when(executions.enqueue(anyLong(), any(), any(), any(), anyString(), any())).thenReturn(DIRECTOR_TASK_1, DIRECTOR_TASK_2);

        // 第一拍：导演派发章节；第二拍：导演收口
        when(contexts.assemble(eq(deciding), eq(firstClaim), isNull())).thenReturn(context(DIRECTOR_TASK_1, 1, true));
        when(contexts.assemble(eq(decidingAgain), eq(secondClaim), isNull())).thenReturn(context(DIRECTOR_TASK_2, 2, false));
        when(decisions.findByRound(RUN_ID, 1)).thenReturn(null);
        when(decisions.findByRound(RUN_ID, 2)).thenReturn(null);
        when(decisions.insert(any())).thenReturn(99L, 100L);
        when(chapterExecution.dispatch(RUN_ID, CHAPTER, 1)).thenReturn(CHAPTER_TASK);
        when(runs.markRunning(RUN_ID, CHAPTER.toString(), CHAPTER_TASK)).thenReturn(1);

        when(runs.transition(RUN_ID, 4L, "RUNNING", "DECIDING", null)).thenReturn(1);
        when(runs.transition(RUN_ID, 5L, "RUNNING", "WAITING_CHILD", null)).thenReturn(1);
        when(runs.transition(RUN_ID, 6L, "QUEUED", null, null)).thenReturn(1);
        when(runs.transition(RUN_ID, 7L, "RUNNING", "DECIDING", null)).thenReturn(1);
        when(runs.transition(RUN_ID, 8L, "READY", null, null)).thenReturn(1);
        when(runs.selectCandidate(RUN_ID, CHAPTER.toString(), CHAPTER_TASK, 19L)).thenReturn(1);
        when(runs.selectCandidateBump(RUN_ID, CHAPTER.toString(), CHAPTER_TASK, 19L)).thenReturn(1);

        var item = mock(com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper.Item.class);
        when(inputs.lockConfirmedItem(RUN_ID, CHAPTER)).thenReturn(item);
        when(inputs.freeze(item)).thenReturn(new BookCreationContextService.Frozen(17L, "fp"));

        // 1. 首拍：QUEUED → 分配导演回合
        advancer.advance(new BookRunWakeup.Event(RUN_ID, 4L));
        // 2. 导演决策 GENERATE_NEXT 提交（模型替身）
        rounds.commit(firstClaim, proposal(BookCreationAction.GENERATE_NEXT, CHAPTER, null, null));
        // 3. 章节子任务完成并结算候选
        advancer.advance(new BookRunWakeup.Event(RUN_ID, null));
        // 4. 下一拍：范围完成前再分配一回合
        advancer.advance(new BookRunWakeup.Event(RUN_ID, 7L));
        // 5. 导演决策 FINISH 提交
        rounds.commit(secondClaim, proposal(BookCreationAction.FINISH, null, new OrdinalRange(1, 1), null));

        verify(executions, times(2)).enqueue(anyLong(), any(), eq(CreationTaskKind.BOOK_DIRECTOR), eq(CreationMode.STANDARD), anyString(), any());
        verify(chapterExecution).dispatch(RUN_ID, CHAPTER, 1);
        verify(runs).transition(RUN_ID, 8L, "READY", null, null);
    }

    @Test
    void directorReviewRangeWaitsForTheReviewThenResumes() {
        Run deciding = run("RUNNING", 5, "DECIDING");
        Run waitingChild = run("RUNNING", 6, "WAITING_CHILD");
        when(runs.lock(RUN_ID)).thenReturn(deciding, deciding, waitingChild);
        when(contexts.assemble(eq(deciding), eq(firstClaim), isNull())).thenReturn(context(DIRECTOR_TASK_1, 1, false));
        Chapter ready = new Chapter(CHAPTER.toString(), 1, "READY", 1, CHAPTER_TASK, "COMPLETED", null,
                19L, 17L, "候选正文", true, 1600);
        when(runs.chapters(RUN_ID)).thenReturn(List.of(ready));
        when(decisions.findByRound(RUN_ID, 1)).thenReturn(null);
        when(decisions.insert(any())).thenReturn(101L);
        when(reviews.createForDirector(any(), eq(new OrdinalRange(1, 1)), anyString()))
                .thenReturn(new BookVolumeReviewService.CreateResult(null, 88L, false));
        when(runs.transition(RUN_ID, 5L, "RUNNING", "WAITING_CHILD", null)).thenReturn(1);

        var outcome = rounds.commit(firstClaim,
                proposal(BookCreationAction.REVIEW_RANGE, null, new OrdinalRange(1, 1), null));

        assertEquals("DISPATCHED", outcome.status());
        assertEquals(88L, outcome.childTaskId());

        // 审查任务终结后唤醒：推进器把父任务放回 QUEUED，导演下一回合续行（不按章节结算）。
        when(reviews.hasLiveReview(RUN_ID)).thenReturn(false);
        when(reviews.directorReviewSettled(RUN_ID)).thenReturn(true);
        when(runs.transition(RUN_ID, 6L, "QUEUED", null, null)).thenReturn(1);
        advancer.advance(new BookRunWakeup.Event(RUN_ID, 6L));

        verify(runs).transition(RUN_ID, 6L, "QUEUED", null, null);
        verify(wakeup).afterTransition(RUN_ID, 7L);
    }

    private static BookCreationDecisionContext context(long taskId, int round, boolean hasNext) {
        var policy = new BookCreationPolicyResolver(true)
                .resolveForNewRun(com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionMode.AUTONOMOUS,
                        CreationMode.STANDARD);
        var identity = new ExecutionIdentity(taskId, RUN_ID, CreationTaskKind.BOOK_DIRECTOR, round);
        return new BookCreationDecisionContext(5, RUN_ID, identity, DecisionRole.DIRECTOR, policy, 3, null, 7, FP,
                new OrdinalRange(1, 1), hasNext ? new ChapterSlot(CHAPTER, 1, 1) : null,
                hasNext ? new Progress(Phase.NEXT_CHAPTER, false, false, false)
                        : new Progress(Phase.RANGE_COMPLETE, true, true, false),
                5_000L, null, null);
    }

    private static BookDirectorDecision proposal(BookCreationAction action, UUID target,
                                                 OrdinalRange range, com.google.gson.JsonObject payload) {
        return new BookDirectorDecision(action, target, range, null, 7, FP, payload, "验收动作", List.of());
    }

    private static Run run(String status, long version, String waitingReason) {
        return new Run(RUN_ID, 5L, 12L, 3L, null, "AUTONOMOUS", "STANDARD", 1, 1, "{}", "{}", status, version,
                true, true, waitingReason, null, "create-fingerprint", null, 7L);
    }
}
