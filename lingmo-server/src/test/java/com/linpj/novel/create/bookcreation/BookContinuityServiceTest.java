package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.mapper.novel.BookContinuityMapper;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper;
import com.linpj.novel.create.pojo.pipeline.BookExecutionClaim;
import com.linpj.novel.create.pojo.pipeline.CreationMode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static com.linpj.novel.create.bookcreation.BookContinuityService.KIND;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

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

    private BookContinuityMapper.Current candidate(Long extractionId, String status) {
        return new BookContinuityMapper.Current(19, 31, 8, 12, key.toString(), 1, 17,
                "fingerprint", "原稿", extractionId, status, null, null, null, null);
    }
}
