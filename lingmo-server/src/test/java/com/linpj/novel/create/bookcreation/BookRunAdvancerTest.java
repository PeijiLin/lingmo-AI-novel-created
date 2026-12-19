package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.mapper.novel.BookCreationRunMapper;
import com.linpj.novel.create.mapper.novel.BookChapterExecutionMapper;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper.Chapter;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper.Run;
import com.linpj.novel.create.pojo.pipeline.ActionReceipt;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BookRunAdvancerTest {
    private static final UUID FIRST = UUID.fromString("22dbbe64-7b97-40eb-8488-9e4db9ee451e");
    private static final UUID SECOND = UUID.fromString("9017eb32-dfd4-45c3-943e-7340afe46839");
    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookRunWakeup wakeup = mock(BookRunWakeup.class);
    private final BookCreationActionExecutor executor = mock(BookCreationActionExecutor.class);
    private final BookCreationPolicyResolver policies = new BookCreationPolicyResolver(false);
    private final BookCreationContextService inputs = mock(BookCreationContextService.class);
    private final BookContinuityService continuity = mock(BookContinuityService.class);
    private final BookCreationExecution executions = mock(BookCreationExecution.class);
    private final BookDirectorContextService directorContexts = mock(BookDirectorContextService.class);
    private final com.linpj.novel.create.config.BookDirectorProperties directorProperties =
            new com.linpj.novel.create.config.BookDirectorProperties();
    private final BookDirectorProgressService directorProgress = mock(BookDirectorProgressService.class);
    private final com.linpj.novel.create.mapper.novel.BookSettlementMapper settlements =
            mock(com.linpj.novel.create.mapper.novel.BookSettlementMapper.class);
    private final BookVolumeReviewService reviews = mock(BookVolumeReviewService.class);
    private final BookRunAdvancer advancer = new BookRunAdvancer(runs, new WorkflowStrategy(),
            new BookCreationActionValidator(policies, runs,
                    mock(com.linpj.novel.create.mapper.novel.BookChapterExecutionMapper.class)), executor, policies, wakeup, inputs, continuity,
            executions, directorContexts, directorProperties, directorProgress, settlements, reviews);

    @Test
    void dispatchesOnlyTheRangeStartAsTrialThroughTheSharedExecutor() {
        when(runs.lock(31L)).thenReturn(run("QUEUED", false, null));
        when(runs.chapters(31L)).thenReturn(List.of(pending(FIRST, 5), pending(SECOND, 6)));
        when(executor.execute(any())).thenAnswer(call -> {
            ValidatedCreationAction action = call.getArgument(0);
            org.junit.jupiter.api.Assertions.assertEquals(FIRST, action.chapter().chapterKey());
            org.junit.jupiter.api.Assertions.assertEquals(31L, action.bookRunId());
            return new ActionReceipt(action.actionId(), 31L, 71L, ActionReceipt.Status.DISPATCHED);
        });
        when(runs.markRunning(31L, FIRST.toString(), 71L)).thenReturn(1);
        when(runs.transition(31L, 4L, "RUNNING", "WAITING_CHILD", null)).thenReturn(1);

        advancer.advance(new BookRunWakeup.Event(31L, 4L));

        verify(executor).execute(any());
        verify(runs).markRunning(31L, FIRST.toString(), 71L);
        verifyNoInteractions(wakeup);
    }

    @Test
    void selectedTrialRequiresContinuityBeforeConfirmationAndNeverDispatchesSecondChapter() {
        var checking = run("QUEUED", false, "CONTINUITY");
        when(runs.lock(31L)).thenReturn(run("RUNNING", false, "WAITING_CHILD"), checking, checking);
        var completed = new Chapter(FIRST.toString(), 5, "RUNNING", 1, 71L, "COMPLETED", null, 19L, 17L,
                "试写正文", false, 1600);
        var pendingExtraction = new Chapter(FIRST.toString(), 5, "READY", 1, 71L, "COMPLETED", null, 19L, 17L,
                "试写正文", false, 1600);
        var checked = new Chapter(FIRST.toString(), 5, "READY", 1, 71L, "COMPLETED", null, 19L, 17L,
                "试写正文", true, 1600);
        when(runs.chapters(31L)).thenReturn(List.of(completed, pending(SECOND, 6)),
                List.of(pendingExtraction, pending(SECOND, 6)), List.of(checked, pending(SECOND, 6)));
        when(runs.selectCandidate(31L, FIRST.toString(), 71L, 19L)).thenReturn(1);
        when(runs.transition(31L, 4L, "QUEUED", null, null)).thenReturn(1);
        when(runs.transition(31L, 4L, "WAITING_CONFIRMATION", "TRIAL", null)).thenReturn(1);

        advancer.advance(new BookRunWakeup.Event(31L, null));
        advancer.advance(new BookRunWakeup.Event(31L, null));
        advancer.advance(new BookRunWakeup.Event(31L, null));

        verify(runs).selectCandidate(31L, FIRST.toString(), 71L, 19L);
        verify(continuity).ensure(checking, FIRST.toString(), 19L);
        verify(runs).transition(31L, 4L, "WAITING_CONFIRMATION", "TRIAL", null);
        verify(wakeup).afterTransition(31L, 5L);
        verifyNoInteractions(executor);
    }

    @Test
    void blockedContinuityPreservesSelectedCandidateAndPreventsFollowingChapter() {
        var run = run("QUEUED", true, "CONTINUITY");
        when(runs.lock(31L)).thenReturn(run);
        var first = new Chapter(FIRST.toString(), 5, "READY", 1, 71L, "COMPLETED", null, 19L, 17L,
                "正文", false, 1600);
        when(runs.chapters(31L)).thenReturn(List.of(first, pending(SECOND, 6)));
        when(continuity.ensure(run, FIRST.toString(), 19L)).thenReturn("存在待处理的约束");
        when(runs.transition(31L, 4L, "NEEDS_ATTENTION", "CONTINUITY", "存在待处理的约束")).thenReturn(1);

        advancer.advance(new BookRunWakeup.Event(31L, null));

        verify(runs).transition(31L, 4L, "NEEDS_ATTENTION", "CONTINUITY", "存在待处理的约束");
        verifyNoInteractions(executor, wakeup);
    }

    @Test
    void confirmedTrialStillWaitsForItsContinuity() {
        when(runs.lock(31L)).thenReturn(run("QUEUED", true, null));
        var first = new Chapter(FIRST.toString(), 5, "READY", 1, 71L, "COMPLETED", null, 19L, 17L, "试写正文", false, 1600);
        when(runs.chapters(31L)).thenReturn(List.of(first, pending(SECOND, 6)));
        when(runs.transition(31L, 4L, "QUEUED", "CONTINUITY", null)).thenReturn(1);

        advancer.advance(new BookRunWakeup.Event(31L, 4L));

        verify(runs).transition(31L, 4L, "QUEUED", "CONTINUITY", null);
        verifyNoInteractions(executor, wakeup);
    }

    @Test
    void advancesConfirmedContinuationInOrderAndVerifiesFinish() {
        when(runs.lock(31L)).thenReturn(run("QUEUED", true, "CONTINUITY"), run("QUEUED", true, null));
        var first = new Chapter(FIRST.toString(), 5, "READY", 1, 71L, "COMPLETED", null, 19L, 17L, "试写正文", true, 1600);
        var second = new Chapter(SECOND.toString(), 6, "READY", 1, 72L, "COMPLETED", null, 20L, 18L, "后续正文", true, 1600);
        when(runs.chapters(31L)).thenReturn(List.of(first, pending(SECOND, 6)), List.of(first, second));
        when(executor.execute(any())).thenAnswer(call -> {
            ValidatedCreationAction action = call.getArgument(0);
            if (action.chapter() != null) {
                org.junit.jupiter.api.Assertions.assertEquals(SECOND, action.chapter().chapterKey());
                return new ActionReceipt(action.actionId(), 31L, 72L, ActionReceipt.Status.DISPATCHED);
            }
            return new ActionReceipt(action.actionId(), 31L, null, ActionReceipt.Status.FINISH_VERIFIED);
        });
        when(runs.markRunning(31L, SECOND.toString(), 72L)).thenReturn(1);
        freeze(FIRST, 17L);
        freeze(SECOND, 18L);
        when(runs.transition(31L, 4L, "RUNNING", "WAITING_CHILD", null)).thenReturn(1);
        when(runs.transition(31L, 4L, "READY", null, null)).thenReturn(1);

        advancer.advance(new BookRunWakeup.Event(31L, null));
        advancer.advance(new BookRunWakeup.Event(31L, null));

        verify(runs).markRunning(31L, SECOND.toString(), 72L);
        verify(runs).transition(31L, 4L, "READY", null, null);
    }

    @Test
    void pausingRunRetainsItsChildAndDoesNotQueueMoreWork() {
        when(runs.lock(31L)).thenReturn(run("PAUSING", false, "WAITING_CHILD"));
        var first = new Chapter(FIRST.toString(), 5, "RUNNING", 1, 71L, "COMPLETED", null, 19L, 17L, "完成稿", false, 1600);
        when(runs.chapters(31L)).thenReturn(List.of(first, pending(SECOND, 6)));
        when(runs.selectCandidate(31L, FIRST.toString(), 71L, 19L)).thenReturn(1);
        when(runs.transition(31L, 4L, "PAUSED", null, null)).thenReturn(1);

        advancer.advance(new BookRunWakeup.Event(31L, null));

        verify(runs).selectCandidate(31L, FIRST.toString(), 71L, 19L);
        verify(runs).transition(31L, 4L, "PAUSED", null, null);
        verifyNoInteractions(executor, wakeup);
    }

    @Test
    void invalidChildResultBlocksTheRunWithoutSelectingACandidate() {
        when(runs.lock(31L)).thenReturn(run("RUNNING", true, "WAITING_CHILD"));
        var first = new Chapter(FIRST.toString(), 5, "RUNNING", 1, 71L, "COMPLETED", null, 19L, 17L, " ", false, 1600);
        when(runs.chapters(31L)).thenReturn(List.of(first, pending(SECOND, 6)));
        when(runs.markChapterBlocked(31L, FIRST.toString(), 71L)).thenReturn(1);
        when(runs.transition(31L, 4L, "NEEDS_ATTENTION", null, "当前章节没有有效候选稿")).thenReturn(1);

        advancer.advance(new BookRunWakeup.Event(31L, null));

        verify(runs, never()).selectCandidate(31L, FIRST.toString(), 71L, 19L);
        verify(runs).markChapterBlocked(31L, FIRST.toString(), 71L);
        verifyNoInteractions(executor, wakeup);
    }

    @Test
    void staleQueueEventAndCancelledRunDoNotDispatch() {
        when(runs.lock(31L)).thenReturn(run("QUEUED", true, null), run("CANCELLED", true, null));

        advancer.advance(new BookRunWakeup.Event(31L, 3L));
        advancer.advance(new BookRunWakeup.Event(31L, null));

        verify(runs).chapters(31L);
        verifyNoInteractions(executor, wakeup);
    }

    @Test
    void completionRacingCancellationRetainsTheCandidateWithoutReopeningRun() {
        when(runs.lock(31L)).thenReturn(run("CANCELLED", true, null));
        var first = new Chapter(FIRST.toString(), 5, "RUNNING", 1, 71L, "COMPLETED", null, 19L, 17L, "完成稿", false, 1600);
        when(runs.chapters(31L)).thenReturn(List.of(first));
        when(runs.selectCandidate(31L, FIRST.toString(), 71L, 19L)).thenReturn(1);
        when(runs.transition(31L, 4L, "CANCELLED", null, null)).thenReturn(1);

        advancer.advance(new BookRunWakeup.Event(31L, null));

        verify(runs).selectCandidate(31L, FIRST.toString(), 71L, 19L);
        verify(runs).transition(31L, 4L, "CANCELLED", null, null);
        verifyNoInteractions(executor, wakeup);
    }

    @Test
    void staleDependenciesCannotFinishAnEntireSavedRange() {
        when(runs.lock(31L)).thenReturn(run("QUEUED", true, null));
        var first = new Chapter(FIRST.toString(), 5, "READY", 1, 71L, "COMPLETED", null, 19L, 17L, "首章", true, 1600);
        var second = new Chapter(SECOND.toString(), 6, "READY", 1, 72L, "COMPLETED", null, 20L, 18L, "次章", true, 1600);
        when(runs.chapters(31L)).thenReturn(List.of(first, second));
        freeze(FIRST, 23L);
        org.junit.jupiter.api.Assertions.assertThrows(BookRunAdvancer.Blocked.class,
                () -> advancer.advance(new BookRunWakeup.Event(31L, null)));
        verifyNoInteractions(executor, wakeup);
    }

    private void freeze(UUID key, long snapshotId) {
        var item = mock(BookChapterExecutionMapper.Item.class);
        when(inputs.lockConfirmedItem(31L, key)).thenReturn(item);
        when(inputs.freeze(item)).thenReturn(new BookCreationContextService.Frozen(snapshotId, "fingerprint"));
    }

    static Run run(String status, boolean trialConfirmed, String wait) {
        return run(status, trialConfirmed, wait, "WORKFLOW");
    }

    static Run run(String status, boolean trialConfirmed, String wait, String executionMode) {
        return new Run(31L, 8L, 12L, 3L, null, executionMode, "STANDARD", 5, 6, "{}", "{}", status,
                4L, true, trialConfirmed, wait, null, "create-fingerprint");
    }

    static Run runWithBaseline(String status, String wait, String baseline) {
        return new Run(31L, 8L, 12L, 3L, null, "WORKFLOW", "STANDARD", 5, 6, baseline, "{}", status,
                4L, true, true, wait, null, "create-fingerprint");
    }

    private BookRunAdvancer autonomousAdvancer() {
        var enabled = new BookCreationPolicyResolver(true);
        return new BookRunAdvancer(runs, new WorkflowStrategy(),
                new BookCreationActionValidator(enabled, runs,
                        mock(com.linpj.novel.create.mapper.novel.BookChapterExecutionMapper.class)), executor,
                enabled, wakeup, inputs, continuity, executions, directorContexts, directorProperties, directorProgress,
                settlements, reviews);
    }

    @Test
    void autonomousModeAllocatesADirectorRoundInsteadOfRunningTheWorkflow() {
        when(runs.lock(31L)).thenReturn(run("QUEUED", true, null, "AUTONOMOUS"));
        when(runs.chapters(31L)).thenReturn(List.of(pending(FIRST, 5), pending(SECOND, 6)));
        when(directorContexts.roundAllowed(31L, FIRST.toString(), 8, 40)).thenReturn(true);
        when(directorContexts.nextRound(31L)).thenReturn(1);
        when(runs.transition(31L, 4L, "RUNNING", "DECIDING", null)).thenReturn(1);

        autonomousAdvancer().advance(new BookRunWakeup.Event(31L, 4L));

        verify(executions).enqueue(12L, 31L, com.linpj.novel.create.pojo.pipeline.CreationTaskKind.BOOK_DIRECTOR,
                com.linpj.novel.create.pojo.pipeline.CreationMode.STANDARD, "book-director:31:1",
                new com.linpj.novel.create.pojo.pipeline.BookDirectorTaskParams(1, 1L));
        verify(runs).transition(31L, 4L, "RUNNING", "DECIDING", null);
        verifyNoInteractions(wakeup);
    }

    @Test
    void exhaustedDirectorRoundsStopTheRunWithoutAllocatingAnotherTask() {
        when(runs.lock(31L)).thenReturn(run("QUEUED", true, null, "AUTONOMOUS"));
        when(runs.chapters(31L)).thenReturn(List.of(pending(FIRST, 5), pending(SECOND, 6)));
        when(directorContexts.roundAllowed(31L, FIRST.toString(), 8, 40)).thenReturn(false);
        when(runs.transition(31L, 4L, "NEEDS_ATTENTION", null, "导演回合已用尽，请核对后继续")).thenReturn(1);

        autonomousAdvancer().advance(new BookRunWakeup.Event(31L, 4L));

        verify(executions, never()).enqueue(anyLong(), any(), any(), any(), any(), any());
        verify(runs).transition(31L, 4L, "NEEDS_ATTENTION", null, "导演回合已用尽，请核对后继续");
    }

    @Test
    void adoptedPrefixWaitsForFormalSettlementBeforeDispatching() {
        String baseline = com.linpj.novel.create.utils.JsonUtil.toJson(
                new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline(2,
                        List.of(new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline.DraftRef(55L, 1, 3L)),
                        List.of()));
        when(runs.lock(31L)).thenReturn(runWithBaseline("QUEUED", null, baseline));
        when(settlements.state(8L)).thenReturn(
                new com.linpj.novel.create.mapper.novel.BookSettlementMapper.BookState(8L, 1L, 0, null));
        when(settlements.maxSettlementOrdinal(8L, 1)).thenReturn(1);
        when(runs.transition(31L, 4L, "QUEUED", "SETTLEMENT", "等待前文章节正式结算")).thenReturn(1);

        advancer.advance(new BookRunWakeup.Event(31L, 4L));

        verifyNoInteractions(executor, wakeup);
    }

    @Test
    void anUnclearedRebuildMarkerInsideThePrefixKeepsTheRunWaiting() {
        String baseline = com.linpj.novel.create.utils.JsonUtil.toJson(
                new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline(2,
                        List.of(new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline.DraftRef(55L, 1, 3L)),
                        List.of()));
        when(runs.lock(31L)).thenReturn(runWithBaseline("QUEUED", null, baseline));
        // 水位已覆盖前缀（1/1），但第 1 章的改稿重建标记未清：继续等待
        when(settlements.state(8L)).thenReturn(
                new com.linpj.novel.create.mapper.novel.BookSettlementMapper.BookState(8L, 1L, 1, 1));
        when(runs.transition(31L, 4L, "QUEUED", "SETTLEMENT", "等待前文章节正式结算")).thenReturn(1);

        advancer.advance(new BookRunWakeup.Event(31L, 4L));

        verifyNoInteractions(executor, wakeup);
    }

    @Test
    void aRebuildMarkerBeyondThePrefixDoesNotBlockTheBaseline() {
        String baseline = com.linpj.novel.create.utils.JsonUtil.toJson(
                new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline(2,
                        List.of(new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline.DraftRef(55L, 1, 3L)),
                        List.of()));
        when(runs.lock(31L)).thenReturn(runWithBaseline("QUEUED", "SETTLEMENT", baseline));
        // 标记章序 2 在前缀（1 章）之后：不影响本基线读取，放行
        when(settlements.state(8L)).thenReturn(
                new com.linpj.novel.create.mapper.novel.BookSettlementMapper.BookState(8L, 1L, 1, 2));
        when(runs.transition(31L, 4L, "QUEUED", null, null)).thenReturn(1);

        advancer.advance(new BookRunWakeup.Event(31L, 4L));

        verify(wakeup).afterTransition(31L, 5L);
        verifyNoInteractions(executor);
    }

    @Test
    void rebuildInProgressKeepsTheSettlementWaitEvenWhenWatermarkCoversPrefix() {
        String baseline = com.linpj.novel.create.utils.JsonUtil.toJson(
                new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline(2,
                        List.of(new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline.DraftRef(55L, 1, 3L)),
                        List.of()));
        when(runs.lock(31L)).thenReturn(runWithBaseline("QUEUED", null, baseline));
        // 水位已越过前缀（3/1），但第 1 章重建标记未清：仍等待
        when(settlements.state(8L)).thenReturn(
                new com.linpj.novel.create.mapper.novel.BookSettlementMapper.BookState(8L, 1L, 3, 1));
        when(runs.transition(31L, 4L, "QUEUED", "SETTLEMENT", "等待前文章节正式结算")).thenReturn(1);

        advancer.advance(new BookRunWakeup.Event(31L, 4L));

        verifyNoInteractions(executor, wakeup);
    }

    @Test
    void prefixChapterWrittenOutsideSettlementLedgerDoesNotBlockTheRun() {
        String baseline = com.linpj.novel.create.utils.JsonUtil.toJson(
                new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline(5,
                        List.of(new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline.DraftRef(51L, 1, 1L),
                                new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline.DraftRef(52L, 2, 1L),
                                new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline.DraftRef(53L, 3, 1L),
                                new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline.DraftRef(54L, 4, 2L)),
                        List.of()));
        when(runs.lock(31L)).thenReturn(runWithBaseline("QUEUED", "SETTLEMENT", baseline));
        // 第 4 章是章节创作台直接写入的，没有 chapter_settlement 记录：水位只到第 3 章不应无限等待
        when(settlements.state(8L)).thenReturn(
                new com.linpj.novel.create.mapper.novel.BookSettlementMapper.BookState(8L, 1L, 3, null));
        when(settlements.maxSettlementOrdinal(8L, 4)).thenReturn(3);
        when(settlements.hasUnsettledPrefix(8L, 4)).thenReturn(false);
        when(runs.transition(31L, 4L, "QUEUED", null, null)).thenReturn(1);

        advancer.advance(new BookRunWakeup.Event(31L, 4L));

        verify(wakeup).afterTransition(31L, 5L);
        verifyNoInteractions(executor);
    }

    @Test
    void pendingAdoptedSettlementStillBlocksEvenWhenWatermarkCoversTrackedOrdinals() {
        String baseline = com.linpj.novel.create.utils.JsonUtil.toJson(
                new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline(2,
                        List.of(new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline.DraftRef(55L, 1, 3L)),
                        List.of()));
        when(runs.lock(31L)).thenReturn(runWithBaseline("QUEUED", null, baseline));
        when(settlements.state(8L)).thenReturn(
                new com.linpj.novel.create.mapper.novel.BookSettlementMapper.BookState(8L, 1L, 1, null));
        when(settlements.maxSettlementOrdinal(8L, 1)).thenReturn(1);
        when(settlements.hasUnsettledPrefix(8L, 1)).thenReturn(true);
        when(runs.transition(31L, 4L, "QUEUED", "SETTLEMENT", "等待前文章节正式结算")).thenReturn(1);

        advancer.advance(new BookRunWakeup.Event(31L, 4L));

        verifyNoInteractions(executor, wakeup);
    }

    @Test
    void settlementCompletionClearsTheWaitAndWakesTheNextRound() {
        String baseline = com.linpj.novel.create.utils.JsonUtil.toJson(
                new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline(2,
                        List.of(new com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline.DraftRef(55L, 1, 3L)),
                        List.of()));
        when(runs.lock(31L)).thenReturn(runWithBaseline("QUEUED", "SETTLEMENT", baseline));
        when(settlements.state(8L)).thenReturn(
                new com.linpj.novel.create.mapper.novel.BookSettlementMapper.BookState(8L, 1L, 1, null));
        when(runs.transition(31L, 4L, "QUEUED", null, null)).thenReturn(1);

        advancer.advance(new BookRunWakeup.Event(31L, 4L));

        verify(wakeup).afterTransition(31L, 5L);
        verifyNoInteractions(executor);
    }

    @Test
    void noProgressBreakerStopsBeforeAllocatingAnotherRound() {
        when(runs.lock(31L)).thenReturn(run("QUEUED", true, null, "AUTONOMOUS"));
        when(runs.chapters(31L)).thenReturn(List.of(pending(FIRST, 5), pending(SECOND, 6)));
        when(directorProgress.violation(31L)).thenReturn("相同动作连续 3 次无进展，已转待处理");
        when(runs.transition(31L, 4L, "NEEDS_ATTENTION", null, "相同动作连续 3 次无进展，已转待处理")).thenReturn(1);

        autonomousAdvancer().advance(new BookRunWakeup.Event(31L, 4L));

        verify(executions, never()).enqueue(anyLong(), any(), any(), any(), any(), any());
        verify(runs).transition(31L, 4L, "NEEDS_ATTENTION", null, "相同动作连续 3 次无进展，已转待处理");
    }

    @Test
    void pausingADecidingRunSettlesToPausedOnceTheDirectorTaskIsTerminal() {
        when(runs.lock(31L)).thenReturn(run("PAUSING", true, "DECIDING", "AUTONOMOUS"));
        when(runs.hasLiveDirectorTask(31L)).thenReturn(false);
        when(runs.transition(31L, 4L, "PAUSED", null, null)).thenReturn(1);

        autonomousAdvancer().advance(new BookRunWakeup.Event(31L, null));

        verify(runs).transition(31L, 4L, "PAUSED", null, null);
    }

    @Test
    void lostDirectorTransitionIsReopenedAsTheNextRound() {
        when(runs.lock(31L)).thenReturn(run("RUNNING", true, "DECIDING", "AUTONOMOUS"));
        when(runs.hasLiveDirectorTask(31L)).thenReturn(false);
        when(directorContexts.latestDecision(31L)).thenReturn(null);
        when(runs.transition(31L, 4L, "QUEUED", null, null)).thenReturn(1);

        autonomousAdvancer().advance(new BookRunWakeup.Event(31L, null));

        verify(runs).transition(31L, 4L, "QUEUED", null, null);
        verify(wakeup).afterTransition(31L, 5L);
    }

    private static Chapter pending(UUID key, int ordinal) {
        return new Chapter(key.toString(), ordinal, "PENDING", 0, null, null, null, null, null, null, false, 1600);
    }
}
