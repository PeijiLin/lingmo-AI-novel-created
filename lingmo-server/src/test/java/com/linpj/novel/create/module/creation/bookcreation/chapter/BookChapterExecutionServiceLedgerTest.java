package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper;
import com.linpj.novel.create.module.creation.mapper.BookDependencyMapper;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService.CandidateOutcome;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.service.CostLedgerService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelRefResolver;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;

/**
 * 整书章节终态入账（I5）：台账须按本章有效档位与用户模型引用入账，
 * 而非写死 STANDARD + 平台模型名。
 */
class BookChapterExecutionServiceLedgerTest {

    @Test
    void finishLedgersUserModelRefAndEffectiveMode() {
        var storage = mock(BookChapterExecutionMapper.class);
        var inputs = mock(BookCreationContextService.class);
        var executions = mock(BookCreationExecution.class);
        var wakeup = mock(BookRunWakeup.class);
        var authorRequests = mock(AuthorRequestService.class);
        var dependencies = mock(BookDependencyMapper.class);
        var costLedger = mock(CostLedgerService.class);
        var resolver = mock(BookModelRefResolver.class);

        var service = new BookChapterExecutionService(storage, inputs, executions, wakeup,
                authorRequests, dependencies, costLedger);
        service.setModelRefs(resolver);

        var claim = new BookExecutionClaim(77L, 8L, 12L, 1L, "{}", 31L);
        var binding = new BookChapterExecutionService.Binding(
                31L, UUID.randomUUID(), 1, 9L, "a".repeat(64));
        var snapshot = mock(BookCreationSnapshot.class);
        when(snapshot.effectiveMode()).thenReturn(CreationMode.PRECISE);
        when(snapshot.ordinal()).thenReturn(1);
        when(snapshot.priorCandidates()).thenReturn(List.of());
        when(snapshot.evidence()).thenReturn(List.of());
        var work = new BookChapterExecutionService.Work(claim, binding, snapshot);

        var userRef = new ModelRef(21L, CreationMode.PRECISE, 5L, 2, "user-model-x");
        when(resolver.resolveForBook(8L, CreationMode.PRECISE)).thenReturn(userRef);

        when(storage.lockLease(anyLong(), anyLong(), anyLong(), anyString(), anyInt(), anyLong(), anyString()))
                .thenReturn(77L);
        when(storage.insertCandidate(anyLong(), anyString(), anyInt(), anyLong(), anyLong(), anyString(), anyString()))
                .thenReturn(1);
        when(storage.recordUsage(anyLong(), anyBoolean(), anyLong())).thenReturn(1);

        var report = new ReviewReport();
        report.setApproved(true);
        var result = new PipelineFinalResult("正文", "WRITING", 1, report,
                PipelineFinalResult.SafetyDisposition.PASSED);
        var outcome = new CandidateOutcome(result, new StageUsage(), false);

        service.finish(work, outcome);

        verify(costLedger).ledgerRun(77L, "PRECISE", 8L, null, userRef);
    }
}
