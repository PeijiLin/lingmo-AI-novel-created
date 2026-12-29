package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.mapper.BookContinuityMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.pojo.BookCreationIssueResolveRequest;
import com.linpj.novel.create.module.creation.pojo.BookCreationIssueBatchResolveRequest;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuityService.KIND;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunAdvancerTest;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;

class BookContinuityServiceTest {
    private final UUID key = UUID.fromString("22dbbe64-7b97-40eb-8488-9e4db9ee451e");
    private final BookContinuityMapper storage = mock(BookContinuityMapper.class);
    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookCreationExecution executions = mock(BookCreationExecution.class);
    private final BookRunWakeup wakeup = mock(BookRunWakeup.class);
    private final BookContinuityService service = new BookContinuityService(storage, runs,
            mock(BookCreationContextService.class), executions, wakeup);
    private final BookExecutionClaim claim = new BookExecutionClaim(81, 8, 12, 2, "{}", 31L);

    @Test
    void keepsHardConstraintReportButPublishesNoContinuityState() {
        var row = candidate(81L, "RUNNING");
        when(storage.execution(81L)).thenReturn(row);
        when(storage.save(eq(19L), eq(81L), eq(2L), isNull(), anyString())).thenReturn(1);
        var report = new BookContinuity.Report("第2天", "渡口", List.of(), List.of(new BookContinuity.Finding(
                "stable-id", BookContinuity.Kind.REVEAL, "第八章揭晓", BookContinuity.Verdict.CONFLICT, "已经揭晓", null)), List.of());
        service.finish(new BookContinuityService.Work(claim, row, null), report);
        verify(executions).complete(81L, KIND, 2L, report);
        verify(wakeup).afterContinuity(31L, 19L, 81L);
    }

    @Test
    void cannotSettleAClaimThatLostItsGeneration() {
        var row = candidate(81L, "RUNNING");
        when(storage.execution(81L)).thenReturn(row);
        var report = new BookContinuity.Report("第2天", "渡口", List.of(), List.of(), List.of());
        assertThrows(BookLeaseLost.class, () -> service.finish(new BookContinuityService.Work(claim, row, null), report));
        verifyNoInteractions(executions, wakeup);
    }

    @Test
    void retriesOnlyFailedExtractionOnExactlyTheSelectedCandidate() {
        var blocked = BookRunAdvancerTest.run("NEEDS_ATTENTION", true, "CONTINUITY");
        when(storage.chapter(31L, key.toString())).thenReturn(candidate(81L, "COMPLETED"), candidate(81L, "FAILED"));
        assertThrows(BusinessException.class, () -> service.retry(blocked, key, 19));
        when(executions.enqueue(eq(12L), eq(31L), eq(KIND), eq(CreationMode.STANDARD),
                eq("book-extraction:19:81"), any())).thenReturn(82L);
        when(storage.attach(19L, 81L, 82L)).thenReturn(1);
        when(runs.transition(31, 4, "QUEUED", "CONTINUITY", null)).thenReturn(1);
        assertEquals(82, service.retry(blocked, key, 19));
        verify(storage).attach(19, 81L, 82);
    }

    private BookContinuityMapper.Current candidateWithReport(String reportJson) {
        return candidateWithReport(19L, key, reportJson);
    }

    private BookContinuityMapper.Current candidateWithReport(long id, UUID chapterKey, String reportJson) {
        return new BookContinuityMapper.Current(id, 31, 8, 12, chapterKey.toString(), 1, 17,
                "fingerprint", "原稿", 81L, "COMPLETED", null, null, null, reportJson, null);
    }

    private static String reportJson(BookContinuity.Verdict verdict) {
        var report = new BookContinuity.Report("第一天", "摘要", List.of(), List.of(new BookContinuity.Finding(
                "c1", BookContinuity.Kind.LOCKED, "第6章才揭晓身份", verdict, "缺少可靠判定", null)), List.of());
        return JsonUtil.toJson(report);
    }

    @Test
    void adjudicationPassesTheReportPublishesStateAndResumesTheRun() {
        var blocked = BookRunAdvancerTest.run("NEEDS_ATTENTION", true, "CONTINUITY");
        when(runs.lockOwned(8L, 31L)).thenReturn(blocked);
        when(storage.chapter(31L, key.toString()))
                .thenReturn(candidateWithReport(reportJson(BookContinuity.Verdict.UNKNOWN)));
        when(storage.updateReport(eq(19L), anyString())).thenReturn(1);
        when(storage.updateState(eq(19L), anyString())).thenReturn(1);
        when(runs.transition(31L, 4L, "QUEUED", null, null)).thenReturn(1);

        service.adjudicate(8L, 31L, key, "c1",
                new BookCreationIssueResolveRequest(4L, 19L, 1, "作者核对：未点明姓名，误报"));

        var captor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(storage).updateReport(eq(19L), captor.capture());
        var updated = JsonUtil.fromJson(captor.getValue(), BookContinuity.Report.class);
        assertTrue(updated.checks().get(0).adjudicated());
        assertTrue(updated.passed());
        verify(storage).updateState(eq(19L), anyString());
        verify(runs, never()).transition(anyLong(), anyLong(), eq("NEEDS_ATTENTION"), any(), any());
        verify(runs).transition(31L, 4L, "QUEUED", null, null);
        verify(wakeup).afterTransition(31L, 5L);
    }

    @Test
    void adjudicationRejectsStaleCandidateBindingAndPassingChecks() {
        var blocked = BookRunAdvancerTest.run("NEEDS_ATTENTION", true, "CONTINUITY");
        when(runs.lockOwned(8L, 31L)).thenReturn(blocked);
        when(storage.chapter(31L, key.toString()))
                .thenReturn(candidateWithReport(reportJson(BookContinuity.Verdict.UNKNOWN)));
        assertThrows(BusinessException.class, () -> service.adjudicate(8L, 31L, key, "c1",
                new BookCreationIssueResolveRequest(4L, 19L, 2, "版本不符")));
        verify(storage, never()).updateReport(anyLong(), anyString());

        when(storage.chapter(31L, key.toString()))
                .thenReturn(candidateWithReport(reportJson(BookContinuity.Verdict.PASS)));
        assertThrows(BusinessException.class, () -> service.adjudicate(8L, 31L, key, "c1",
                new BookCreationIssueResolveRequest(4L, 19L, 1, "已通过无需裁定")));
        verify(storage, never()).updateReport(anyLong(), anyString());
    }

    @Test
    void batchAdjudicationAppliesEveryItemAndResumesTheRunOnce() {
        var blocked = BookRunAdvancerTest.run("NEEDS_ATTENTION", true, "CONTINUITY");
        var key2 = UUID.fromString("6b0c1a2d-3e4f-4a5b-8c9d-0e1f2a3b4c5d");
        when(runs.lockOwned(8L, 31L)).thenReturn(blocked);
        when(storage.chapter(31L, key.toString())).thenReturn(candidateWithReport(19L, key, reportJson(BookContinuity.Verdict.UNKNOWN)));
        when(storage.chapter(31L, key2.toString())).thenReturn(candidateWithReport(20L, key2, reportJson(BookContinuity.Verdict.UNKNOWN)));
        when(storage.updateReport(anyLong(), anyString())).thenReturn(1);
        when(storage.updateState(anyLong(), anyString())).thenReturn(1);
        when(runs.transition(31L, 4L, "QUEUED", null, null)).thenReturn(1);

        int applied = service.adjudicateBatch(8L, 31L, new BookCreationIssueBatchResolveRequest(4L, List.of(
                new BookCreationIssueBatchResolveRequest.Item(key, "c1", 19L, 1, "作者核对：误报一"),
                new BookCreationIssueBatchResolveRequest.Item(key2, "c1", 20L, 1, "作者核对：误报二"))));

        assertEquals(2, applied);
        verify(storage, times(2)).updateReport(anyLong(), anyString());
        verify(storage, times(2)).updateState(anyLong(), anyString());
        verify(runs, times(1)).transition(31L, 4L, "QUEUED", null, null);
        verify(wakeup, times(1)).afterTransition(31L, 5L);
    }

    @Test
    void batchAdjudicationValidatesEveryBindingBeforeWriting() {
        var blocked = BookRunAdvancerTest.run("NEEDS_ATTENTION", true, "CONTINUITY");
        when(runs.lockOwned(8L, 31L)).thenReturn(blocked);
        when(storage.chapter(31L, key.toString())).thenReturn(candidateWithReport(19L, key, reportJson(BookContinuity.Verdict.UNKNOWN)));

        assertThrows(BusinessException.class, () -> service.adjudicateBatch(8L, 31L,
                new BookCreationIssueBatchResolveRequest(4L, List.of(
                        new BookCreationIssueBatchResolveRequest.Item(key, "c1", 19L, 1, "作者核对：误报"),
                        new BookCreationIssueBatchResolveRequest.Item(key, "c1", 19L, 2, "候选版本不符")))));

        verify(storage, never()).updateReport(anyLong(), anyString());
        verify(runs, never()).transition(anyLong(), anyLong(), any(), any(), any());
    }

    @Test
    void finishPublishesConflictAndCompletedContinuityEvents() {
        var publisher = mock(com.linpj.novel.create.module.creation.bookcreation.run.BookRunEventPublisher.class);
        service.setEventPublisher(publisher);
        var row = candidate(81L, "RUNNING");
        when(storage.execution(81L)).thenReturn(row);
        when(storage.save(eq(19L), eq(81L), eq(2L), any(), anyString())).thenReturn(1);
        when(runs.chapters(31L)).thenReturn(List.of(
                new BookCreationRunMapper.Chapter(key.toString(), 4, "READY", 1, 71L, "COMPLETED",
                        null, null, 19L, 17L, "原稿", false, 1600)));

        var conflictReport = new BookContinuity.Report("第2天", "发现提前揭晓", List.of(), List.of(
                new BookContinuity.Finding("c1", BookContinuity.Kind.REVEAL, "第八章揭晓",
                        BookContinuity.Verdict.CONFLICT, "已经揭晓", null),
                new BookContinuity.Finding("c2", BookContinuity.Kind.LOCKED, "已通过",
                        BookContinuity.Verdict.PASS, "ok", null)), List.of());
        service.finish(new BookContinuityService.Work(claim, row, null), conflictReport);
        verify(publisher).publishStage(31L, key.toString(), 4, "CONTINUITY", "CONFLICT", 1);
        verify(publisher).publishConflict(31L, key.toString(), 4, "发现提前揭晓", 1);

        var passReport = new BookContinuity.Report("第2天", "全部通过", List.of(), List.of(
                new BookContinuity.Finding("c2", BookContinuity.Kind.LOCKED, "已通过",
                        BookContinuity.Verdict.PASS, "ok", null)), List.of());
        service.finish(new BookContinuityService.Work(claim, row, null), passReport);
        verify(publisher).publishStage(31L, key.toString(), 4, "CONTINUITY", "COMPLETED", 1);
        verify(publisher, times(2)).clearChapterBuffer(31L, key.toString());
    }

    @Test
    void retryPublishesContinuityWaitingReasonAndFailClearsBuffer() {
        var publisher = mock(com.linpj.novel.create.module.creation.bookcreation.run.BookRunEventPublisher.class);
        service.setEventPublisher(publisher);
        var blocked = BookRunAdvancerTest.run("NEEDS_ATTENTION", true, "CONTINUITY");
        var failedCandidate = candidate(81L, "FAILED");
        when(storage.chapter(31L, key.toString())).thenReturn(failedCandidate);
        when(runs.chapters(31L)).thenReturn(List.of(
                new BookCreationRunMapper.Chapter(key.toString(), 4, "READY", 1, 71L, "COMPLETED",
                        null, null, 19L, 17L, "原稿", false, 1600)));
        when(executions.enqueue(eq(12L), eq(31L), eq(KIND), eq(CreationMode.STANDARD),
                eq("book-extraction:19:81"), any())).thenReturn(82L);
        when(storage.attach(19L, 81L, 82L)).thenReturn(1);
        when(runs.transition(31L, 4L, "QUEUED", "CONTINUITY", null)).thenReturn(1);

        service.retry(blocked, key, 19L);
        verify(publisher).publishStage(31L, key.toString(), 4, "CONTINUITY", "STARTED", 1);
        verify(publisher).publishRunStatus(31L, "QUEUED", "CONTINUITY");

        when(executions.fail(81L, KIND, 2L, "timeout", "TIMEOUT")).thenReturn(true);
        when(storage.execution(81L)).thenReturn(failedCandidate);
        service.fail(claim, "timeout", com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure.Kind.TIMEOUT);
        verify(publisher).publishStage(31L, key.toString(), 4, "CONTINUITY", "FAILED", 1);
        verify(publisher).clearChapterBuffer(31L, key.toString());
    }

    @Test
    void adjudicationPassingClearsChapterBuffer() {
        var publisher = mock(com.linpj.novel.create.module.creation.bookcreation.run.BookRunEventPublisher.class);
        service.setEventPublisher(publisher);
        var blocked = BookRunAdvancerTest.run("NEEDS_ATTENTION", true, "CONTINUITY");
        when(runs.lockOwned(8L, 31L)).thenReturn(blocked);
        when(runs.chapters(31L)).thenReturn(List.of(
                new BookCreationRunMapper.Chapter(key.toString(), 1, "READY", 1, 71L, "COMPLETED",
                        null, null, 19L, 17L, "原稿", false, 1600)));
        when(storage.chapter(31L, key.toString()))
                .thenReturn(candidateWithReport(reportJson(BookContinuity.Verdict.UNKNOWN)));
        when(storage.updateReport(eq(19L), anyString())).thenReturn(1);
        when(storage.updateState(eq(19L), anyString())).thenReturn(1);
        when(runs.transition(31L, 4L, "QUEUED", null, null)).thenReturn(1);

        service.adjudicate(8L, 31L, key, "c1",
                new BookCreationIssueResolveRequest(4L, 19L, 1, "作者核对：误报"));

        verify(publisher).publishStage(31L, key.toString(), 1, "CONTINUITY", "COMPLETED", 1);
        verify(publisher).clearChapterBuffer(31L, key.toString());
        verify(publisher).publishRunStatus(31L, "QUEUED", null);
    }

    private BookContinuityMapper.Current candidate(Long extractionId, String status) {
        return new BookContinuityMapper.Current(19, 31, 8, 12, key.toString(), 1, 17,
                "fingerprint", "原稿", extractionId, status, null, null, null, null);
    }
}
