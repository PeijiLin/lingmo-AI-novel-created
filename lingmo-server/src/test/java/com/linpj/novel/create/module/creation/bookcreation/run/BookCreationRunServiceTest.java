package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Chapter;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.NewRun;
import com.linpj.novel.create.module.creation.mapper.BookSettlementMapper;
import com.linpj.novel.create.module.creation.mapper.BookPlanMapper;
import com.linpj.novel.create.module.creation.mapper.BookModelCallMapper;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunRequest;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunRequest.Transition;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline.DraftRef;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.UUID;

import static com.linpj.novel.create.module.creation.bookcreation.run.BookCreationRunService.Operation.CANCEL;
import static com.linpj.novel.create.module.creation.bookcreation.run.BookCreationRunService.Operation.PAUSE;
import static com.linpj.novel.create.module.creation.bookcreation.run.BookCreationRunService.Operation.RESUME;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuityService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookPendingService;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookPlanRow;

class BookCreationRunServiceTest {
    private static final UUID FIRST = UUID.fromString("22dbbe64-7b97-40eb-8488-9e4db9ee451e");
    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookPlanMapper plans = mock(BookPlanMapper.class);
    private final CreateBookMapper drafts = mock(CreateBookMapper.class);
    private final BookCreationContextService inputs = mock(BookCreationContextService.class);
    private final BookRunWakeup wakeup = mock(BookRunWakeup.class);
    private final BookRunAdvancer advancer = mock(BookRunAdvancer.class);
    private final BookModelCallMapper calls = mock(BookModelCallMapper.class);
    private final BookContinuityService continuity = mock(BookContinuityService.class);
    private final BookRunRevisionService revisions = mock(BookRunRevisionService.class);
    private final BookDirectorDecisionMapper decisions = mock(BookDirectorDecisionMapper.class);
    private final BookPendingService pending = mock(BookPendingService.class);
    private final BookSettlementMapper settlements = mock(BookSettlementMapper.class);
    private final BookCreationRunService service = new BookCreationRunService(runs, plans, drafts,
            new BookCreationPolicyResolver(false), inputs, advancer, wakeup, calls, continuity, revisions,
            decisions, pending, settlements);

    @Test
    void versionedSwitchSealsBeforeCreatingTheSuccessorAndReusesBeforePublishing() {
        var source = run("PAUSED", 4, true, null, 1, 3, "old");
        var request = new BookCreationRunRequest(14, 3L, null, null, 1, 3, true, "switch", 31L, 4L);
        when(plans.lockBook(8L)).thenReturn(8L);
        when(runs.lockOwned(8L, 31L)).thenReturn(source);
        when(plans.lock(8L, 14L)).thenReturn(new BookPlanRow(14L, 8L, 2, 3L, 12L, "CONFIRMED",
                null, null, "[]", null, JsonUtil.toJson(BookContinuationBaseline.empty()), java.time.Instant.now()));
        when(drafts.selectList(any())).thenReturn(List.of());
        when(runs.lastOrdinal(14L)).thenReturn(3);
        when(runs.insert(any())).thenReturn(32L);
        when(runs.insertChapters(32L, 14L, 1, 3)).thenReturn(3);
        when(runs.find(8L, 32L)).thenReturn(run("QUEUED", 1, true, null, 1, 3, "new"));

        service.create(8L, request);

        var ordered = org.mockito.Mockito.inOrder(revisions, runs, wakeup);
        ordered.verify(revisions).seal(source);
        ordered.verify(runs).insert(any());
        ordered.verify(revisions).completeSwitch(source, 32L, 14L, 1, 3, true);
        ordered.verify(wakeup).afterTransition(32L, 1L);
    }

    @Test
    void queryShowsRetryTimeAndSeparatesActualHeldAndUncertainUsage() {
        var retry = java.time.Instant.parse("2026-12-04T07:30:00Z");
        when(runs.find(8L, 31L)).thenReturn(run("RUNNING", 4, false, "WAITING_CHILD", 5, 6, "key"));
        when(runs.chapters(31L)).thenReturn(List.of(new Chapter(FIRST.toString(), 5, "RUNNING", 1, 71L,
                "PENDING", "模型限流", null, null, null, false, 1600)));
        when(calls.runUsage(31L)).thenReturn(new BookModelCallMapper.Usage(850L, 100L, 32000L));
        when(calls.runWaits(31L)).thenReturn(List.of(new BookModelCallMapper.TaskWait(71L, "RATE_LIMIT", "模型限流", retry)));

        var result = service.get(8L, 31L);

        assertEquals(850L, result.totalTokens());
        assertEquals(100L, result.usage().reservedTokens());
        assertEquals(32000L, result.usage().uncertainTokens());
        assertEquals("RETRY_WAIT", result.chapters().get(0).status());
        assertEquals(retry, result.chapters().get(0).retryAt());
    }

    @Test
    void createBindsSavedPolicyAndQueuesOnlyOnceForEquivalentDefaults() {
        when(plans.lockBook(8L)).thenReturn(8L);
        when(plans.lock(8L, 12L)).thenReturn(plan("CONFIRMED", BookContinuationBaseline.empty()));
        when(runs.lastOrdinal(12L)).thenReturn(20);
        when(drafts.selectList(any())).thenReturn(List.of());
        when(runs.insert(any())).thenReturn(31L);
        when(runs.insertChapters(31L, 12L, 1, 12)).thenReturn(12);
        when(runs.find(8L, 31L)).thenReturn(run("QUEUED", 1, false, null, 1, 12, "fingerprint"));
        var original = service.create(8L, request(null, null, null, null));

        var newRun = ArgumentCaptor.forClass(NewRun.class);
        verify(runs).insert(newRun.capture());
        assertEquals("WORKFLOW", newRun.getValue().executionMode());
        assertTrue(newRun.getValue().permissions().contains("executionPolicy"));
        assertEquals(12, newRun.getValue().endOrdinal());
        when(runs.findByKey(8L, "create-key")).thenReturn(
                run("QUEUED", 1, false, null, 1, 12, newRun.getValue().fingerprint()));
        assertEquals(original, service.create(8L, request(" workflow ", CreationMode.STANDARD, null, true)));
        assertThrows(BusinessException.class, () -> service.create(8L, request(null, null, 10, null)));
        verify(runs).insert(any());
        verify(wakeup).afterTransition(31L, 1L);
    }

    @Test
    void continuationUsesVerifiedFirstUnwrittenChapterAndRejectsStaleBaseline() {
        var prefix = new BookContinuationBaseline(2, List.of(new DraftRef(44, 1, 2)), List.of());
        when(plans.lockBook(8L)).thenReturn(8L);
        when(plans.lock(8L, 12L)).thenReturn(plan("CONFIRMED", prefix));
        when(runs.lastOrdinal(12L)).thenReturn(6);
        var chapter = new CreateBook();
        chapter.setId(44L);
        chapter.setBookId(8L);
        chapter.setNumber(1);
        chapter.setContentRevision(3L);
        chapter.setContent("已有正文");
        when(drafts.selectList(any())).thenReturn(List.of(chapter));
        assertThrows(BusinessException.class, () -> service.create(8L, request(null, null, null, false)));
        verify(runs, never()).insert(any());
        chapter.setContentRevision(2L);
        when(runs.insert(any())).thenReturn(31L);
        when(runs.insertChapters(31L, 12L, 2, 6)).thenReturn(5);
        when(runs.find(8L, 31L)).thenReturn(run("QUEUED", 1, false, null, 2, 6, "fingerprint"));

        assertEquals(2, service.create(8L, request(null, null, null, false)).startOrdinal());
        verify(runs).insertChapters(31L, 12L, 2, 6);
    }

    @Test
    void limitsRangeAndRejectsASecondActiveRun() {
        assertEquals(16, BookCreationRunService.resolveEnd(5, null, 50));
        assertThrows(BusinessException.class, () -> BookCreationRunService.resolveEnd(5, 17, 50));
        when(plans.lockBook(8L)).thenReturn(8L);
        when(runs.hasActiveRun(8L)).thenReturn(true);
        assertThrows(BusinessException.class, () -> service.create(8L, request(null, null, null, null)));
        verify(runs, never()).insert(any());
        verifyNoInteractions(wakeup);
    }

    @Test
    void confirmsUnchangedTrialAndExpandsRangeWithoutResettingChapter() {
        givenTrial(17L);
        when(runs.insertChapters(31L, 12L, 7, 7)).thenReturn(1);
        when(runs.confirmTrial(31L, 4L, 7, true)).thenReturn(1);
        when(runs.find(8L, 31L)).thenReturn(run("QUEUED", 5, true, null, 5, 7, "fingerprint"));

        var result = service.change(8L, 31L, RESUME, new Transition(4L, 7));

        assertTrue(result.trialConfirmed());
        verify(runs, never()).resetTrial(31L, FIRST.toString(), 19L);
        verify(runs).insertChapters(31L, 12L, 7, 7);
        verify(wakeup).afterTransition(31L, 5L);
        var saved = ArgumentCaptor.forClass(String.class);
        verify(runs).recordCommand(org.mockito.ArgumentMatchers.eq(31L), org.mockito.ArgumentMatchers.eq(4L), saved.capture());
        when(runs.commandFingerprint(31L, 4L)).thenReturn(saved.getValue());
        when(runs.lockOwned(8L, 31L)).thenReturn(run("RUNNING", 6, true, "WAITING_CHILD", 5, 7, "fingerprint"));
        assertEquals(6L, service.change(8L, 31L, RESUME, new Transition(4L, 7)).version());
        assertThrows(BusinessException.class, () -> service.change(8L, 31L, RESUME, new Transition(4L, 6)));
        verify(wakeup).afterTransition(31L, 5L);
    }

    @Test
    void changedInputQueuesANewTrialAndRetainsTheOldCandidateRecord() {
        givenTrial(18L);
        when(runs.trimPendingRange(31L, 5)).thenReturn(1);
        when(runs.resetTrial(31L, FIRST.toString(), 19L)).thenReturn(1);
        when(runs.confirmTrial(31L, 4L, 5, false)).thenReturn(1);
        when(runs.find(8L, 31L)).thenReturn(run("QUEUED", 5, false, null, 5, 5, "fingerprint"));

        service.change(8L, 31L, RESUME, new Transition(4L, 5));

        verify(runs).resetTrial(31L, FIRST.toString(), 19L);
        verify(runs).confirmTrial(31L, 4L, 5, false);
        verify(wakeup).afterTransition(31L, 5L);
    }

    @Test
    void pauseWaitsForChildAndCancelStopsUndeliveredChaptersWithoutNewWakeups() {
        var pausing = run("PAUSING", 5, true, "WAITING_CHILD", 5, 6, "fingerprint");
        when(runs.lockOwned(8L, 31L)).thenReturn(run("RUNNING", 4, true, "WAITING_CHILD", 5, 6, "fingerprint"),
                pausing);
        when(runs.transition(31L, 4L, "PAUSING", "WAITING_CHILD", null)).thenReturn(1);
        when(runs.transition(31L, 5L, "CANCELLED", null, null)).thenReturn(1);
        when(runs.recordCommand(org.mockito.ArgumentMatchers.eq(31L), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyString())).thenReturn(1);
        when(runs.find(8L, 31L)).thenReturn(run("PAUSING", 5, true, "WAITING_CHILD", 5, 6, "fingerprint"),
                run("CANCELLED", 6, true, null, 5, 6, "fingerprint"));
        var chapter = new Chapter(FIRST.toString(), 5, "RUNNING", 1, 71L, "COMPLETED", null, 19L, 17L,
                "完成稿", false, 1600);
        when(runs.chapters(31L)).thenReturn(List.of(chapter));

        assertEquals("PAUSING", service.change(8L, 31L, PAUSE, new Transition(4, null)).status());
        assertEquals("CANCELLED", service.change(8L, 31L, CANCEL, new Transition(5, null)).status());

        verify(advancer).retainCandidate(pausing, chapter);
        verify(runs).cancelUndelivered(31L);
        verify(runs).cancelUnready(31L);
        verifyNoInteractions(wakeup);
    }

    @Test
    void decisionHistoryIsMappedWithEvidenceAndUsage() {
        when(runs.find(8L, 31L)).thenReturn(run("RUNNING", 4, true, "DECIDING", 5, 6, "fingerprint"));
        when(decisions.listByRun(31L, 50)).thenReturn(List.of(new BookDirectorDecisionMapper.Row(9L, 31L, 2, 71L,
                "a0c6b43b-14e1-4b05-8a99-1817d479bb68", "GENERATE_NEXT", FIRST.toString(), null, null, null,
                "生成最早待写章节", "[7,9]", null, "b".repeat(64), 4L, "DISPATCHED", 72L, 10L, 20L, 30L,
                null, java.time.Instant.parse("2026-12-06T08:00:00Z"))));

        var history = service.decisions(8L, 31L, 50);

        assertEquals(1, history.size());
        assertEquals(List.of(7L, 9L), history.get(0).evidenceIds());
        assertEquals(30L, history.get(0).totalTokens());
        assertThrows(BusinessException.class, () -> service.decisions(8L, 31L, 0));
    }

    @Test
    void rebuildRebasesPlanToCurrentDraftsCancelsStaleRunAndStartsRunForRemainingChapters() {
        // 旧规划：第 5–7 章（旧前缀绑定第 1 章 rev1）；当前第 1 章已 rev2、第 5 章已落成正文 → 新基线起点 6
        var oldBaseline = new BookContinuationBaseline(5, List.of(
                new DraftRef(41, 1, 1), new DraftRef(42, 2, 1), new DraftRef(43, 3, 1), new DraftRef(44, 4, 2)), List.of());
        var newBaseline = new BookContinuationBaseline(6, List.of(
                new DraftRef(41, 1, 2), new DraftRef(42, 2, 1), new DraftRef(43, 3, 1), new DraftRef(44, 4, 2),
                new DraftRef(45, 5, 1)), List.of());
        String oldIntent = JsonUtil.toJson(new com.linpj.novel.create.module.creation.pojo.BookPlanRequest.Intent(
                "梗概", 7500, 3, 2500, "第三人称", "克制", List.of(), List.of(), List.of(3)));
        String volumeKey = "7c72e6d5-9c5f-4a5e-8f2c-1a2b3c4d5e6f";
        var oldRun = new BookCreationRunMapper.Run(31L, 8L, 12L, 3L, null, "WORKFLOW", "STANDARD", 5, 7,
                JsonUtil.toJson(oldBaseline), "{}", "NEEDS_ATTENTION", 22L, false, true, null,
                "已绑定的前文正文版本冲突，第 1 章", "fp");
        when(runs.find(8L, 31L)).thenReturn(oldRun);
        when(plans.lockBook(8L)).thenReturn(8L);
        when(plans.lock(8L, 12L)).thenReturn(new BookPlanRow(12L, 8L, 1, 3L, null, "CONFIRMED",
                oldIntent, "{\"mainPlot\":\"主线\",\"endingDirection\":\"结局\"}", "[]", null,
                JsonUtil.toJson(oldBaseline), java.time.Instant.now()));
        when(drafts.selectList(any())).thenReturn(List.of(
                draft(41L, 1, 2), draft(42L, 2, 1), draft(43L, 3, 1), draft(44L, 4, 2), draft(45L, 5, 1)));
        when(plans.cardJson(12L, 6)).thenReturn("{\"targetWords\":2500}");
        when(plans.cardJson(12L, 7)).thenReturn("{\"targetWords\":2500}");
        when(plans.listVolumes(12L)).thenReturn(List.of(new BookPlanMapper.Volume(1L, volumeKey, 1, 5, 7, 7500,
                "目标", "冲突", "转折", "变化", "条件", "{}", "SUMMARY", 1L)));
        when(plans.insert(org.mockito.ArgumentMatchers.eq(8L), org.mockito.ArgumentMatchers.eq(12L), any(), any()))
                .thenReturn(13L);
        when(plans.copyCards(12L, 13L)).thenReturn(3);
        when(plans.copyOutline(12L, 13L)).thenReturn(1);
        when(plans.saveDraft(org.mockito.ArgumentMatchers.eq(13L), org.mockito.ArgumentMatchers.eq(1L),
                org.mockito.ArgumentMatchers.eq("GENERATING"), any())).thenReturn(1);
        when(plans.confirm(org.mockito.ArgumentMatchers.eq(13L), org.mockito.ArgumentMatchers.eq(2L), any())).thenReturn(1);
        when(runs.chapters(31L)).thenReturn(List.of());
        when(runs.transition(31L, 22L, "CANCELLED", null, null)).thenReturn(1);
        when(plans.lock(8L, 13L)).thenReturn(new BookPlanRow(13L, 8L, 2, 4L, 12L, "CONFIRMED",
                oldIntent, "{}", "[]", null, JsonUtil.toJson(newBaseline), java.time.Instant.now()));
        when(runs.lastOrdinal(13L)).thenReturn(7);
        when(runs.insert(any())).thenReturn(32L);
        when(runs.insertChapters(32L, 13L, 6, 7)).thenReturn(2);
        when(runs.find(8L, 32L)).thenReturn(new BookCreationRunMapper.Run(32L, 8L, 13L, 4L, null, "WORKFLOW",
                "STANDARD", 6, 7, JsonUtil.toJson(newBaseline), "{}", "QUEUED", 1L, false, true, null, null, "fp"));

        var result = service.rebuild(8L, 31L, new BookCreationRunRequest.Rebuild(22L));

        assertEquals(32L, result.id());
        assertEquals(6, result.startOrdinal());
        assertEquals(7, result.endOrdinal());
        var intentJson = ArgumentCaptor.forClass(String.class);
        verify(plans).insert(org.mockito.ArgumentMatchers.eq(8L), org.mockito.ArgumentMatchers.eq(12L), intentJson.capture(), any());
        assertTrue(intentJson.getValue().contains("\"chapterCount\":2"));
        assertTrue(intentJson.getValue().contains("\"targetTotalWords\":5000"));
        assertTrue(intentJson.getValue().contains("\"volumeChapterCounts\":[2]"));
        verify(plans).deleteCardsRange(13L, 5, 5);
        verify(plans).clearVolumes(13L);
        verify(plans).insertVolume(org.mockito.ArgumentMatchers.eq(13L), org.mockito.ArgumentMatchers.eq(volumeKey),
                org.mockito.ArgumentMatchers.eq(1), org.mockito.ArgumentMatchers.eq(6), org.mockito.ArgumentMatchers.eq(7),
                org.mockito.ArgumentMatchers.eq(7500), any(), any(), any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.eq("SUMMARY"));
        verify(runs).transition(31L, 22L, "CANCELLED", null, null);
        var newRun = ArgumentCaptor.forClass(NewRun.class);
        verify(runs).insert(newRun.capture());
        assertEquals(13L, newRun.getValue().planId());
        assertEquals(6, newRun.getValue().startOrdinal());
        assertEquals(7, newRun.getValue().endOrdinal());
        verify(wakeup).afterTransition(32L, 1L);
    }

    @Test
    void rebuildRejectsStaleVersionAndCancelledRun() {
        var oldBaseline = new BookContinuationBaseline(5, List.of(), List.of());
        when(runs.find(8L, 31L)).thenReturn(new BookCreationRunMapper.Run(31L, 8L, 12L, 3L, null, "WORKFLOW",
                "STANDARD", 5, 7, JsonUtil.toJson(oldBaseline), "{}", "NEEDS_ATTENTION", 22L, false, true,
                null, null, "fp"));
        assertThrows(BusinessException.class, () -> service.rebuild(8L, 31L, new BookCreationRunRequest.Rebuild(21L)));
        when(runs.find(8L, 31L)).thenReturn(new BookCreationRunMapper.Run(31L, 8L, 12L, 3L, null, "WORKFLOW",
                "STANDARD", 5, 7, JsonUtil.toJson(oldBaseline), "{}", "CANCELLED", 23L, false, true,
                null, null, "fp"));
        assertThrows(BusinessException.class, () -> service.rebuild(8L, 31L, new BookCreationRunRequest.Rebuild(23L)));
        verify(runs, never()).insert(any());
        verify(runs, never()).transition(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(),
                any(), any(), any());
    }

    private static CreateBook draft(long id, int number, long revision) {
        CreateBook draft = new CreateBook();
        draft.setId(id);
        draft.setBookId(8L);
        draft.setNumber(number);
        draft.setTitle("第" + number + "章");
        draft.setContentRevision(revision);
        draft.setContent("正文" + number);
        return draft;
    }

    private void givenTrial(long frozenId) {
        var waiting = run("WAITING_CONFIRMATION", 4, false, "TRIAL", 5, 6, "fingerprint");
        when(runs.lockOwned(8L, 31L)).thenReturn(waiting);
        when(runs.lastOrdinal(12L)).thenReturn(10);
        when(runs.chapters(31L)).thenReturn(List.of(new Chapter(FIRST.toString(), 5, "READY", 1, 71L,
                "COMPLETED", null, 19L, 17L, "试写正文", true, 1600)));
        var item = mock(BookChapterExecutionMapper.Item.class);
        when(inputs.lockConfirmedItem(31L, FIRST)).thenReturn(item);
        when(inputs.freeze(item)).thenReturn(new BookCreationContextService.Frozen(frozenId, "snapshot"));
        when(runs.recordCommand(org.mockito.ArgumentMatchers.eq(31L), org.mockito.ArgumentMatchers.eq(4L),
                org.mockito.ArgumentMatchers.anyString())).thenReturn(1);
    }

    private static BookPlanRow plan(String status, BookContinuationBaseline baseline) {
        return new BookPlanRow(12L, 8L, 1, 3L, null, status, null, null, "[]", null,
                JsonUtil.toJson(baseline), java.time.Instant.now());
    }

    private static BookCreationRunMapper.Run run(String status, long version, boolean confirmed, String wait,
                                                  int start, int end, String fingerprint) {
        return new BookCreationRunMapper.Run(31L, 8L, 12L, 3L, null, "WORKFLOW", "STANDARD", start, end, "{}", "{}",
                status, version, true, confirmed, wait, null, fingerprint);
    }

    private static BookCreationRunRequest request(String executionMode, CreationMode mode, Integer end, Boolean trial) {
        return new BookCreationRunRequest(12L, 3L, executionMode, mode, null, end, trial, "create-key", null);
    }
}
