package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.service.CostLedgerService;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;

/**
 * 章节租约续约测试（Task 7）：续约不得抢全局准入锁——准入锁只在 claim（开新章）时持有，
 * 续约抢锁会与开章串行化、DB 抖动时租约过期导致整章重算。
 */
class BookChapterExecutionRenewTest {

    @Test
    void renewDoesNotTakeAdmissionLock() {
        var storage = mock(BookChapterExecutionMapper.class);
        var executions = mock(BookCreationExecution.class);
        var service = new BookChapterExecutionService(storage, mock(BookCreationContextService.class),
                executions, mock(BookRunWakeup.class), mock(AuthorRequestService.class),
                mock(com.linpj.novel.create.module.creation.mapper.BookDependencyMapper.class),
                mock(CostLedgerService.class));
        when(storage.lockLease(anyLong(), anyLong(), anyLong(), anyString(),
                org.mockito.ArgumentMatchers.anyInt(), anyLong(), anyString()))
                .thenReturn(1L);
        when(storage.renew(5L, 2L)).thenReturn(1);
        var claim = new BookExecutionClaim(5L, 7L, 9L, 2L, "{}", 11L);
        var binding = new BookChapterExecutionService.Binding(
                11L, UUID.randomUUID(), 1, 3L, "a".repeat(64));
        var work = new BookChapterExecutionService.Work(claim, binding, mock(BookCreationSnapshot.class));

        service.renew(work);

        verify(executions, never()).lockChapterAdmission();
        verify(storage).renew(5L, 2L);
    }

    @Test
    void recordContextSkipsStageAccounting() {
        // CONTEXT manifest 经 journal 落盘只是观测产物：不得改 current_stage、不得重复记 token
        var storage = mock(BookChapterExecutionMapper.class);
        var service = new BookChapterExecutionService(storage, mock(BookCreationContextService.class),
                mock(BookCreationExecution.class), mock(BookRunWakeup.class), mock(AuthorRequestService.class),
                mock(com.linpj.novel.create.module.creation.mapper.BookDependencyMapper.class),
                mock(CostLedgerService.class));
        when(storage.lockLease(anyLong(), anyLong(), anyLong(), anyString(),
                org.mockito.ArgumentMatchers.anyInt(), anyLong(), anyString()))
                .thenReturn(1L);
        when(storage.insertArtifact(anyLong(), anyLong(), anyString(), anyString(),
                org.mockito.ArgumentMatchers.anyInt(), anyString(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(1);
        var claim = new BookExecutionClaim(5L, 7L, 9L, 2L, "{}", 11L);
        var binding = new BookChapterExecutionService.Binding(
                11L, UUID.randomUUID(), 1, 3L, "a".repeat(64));
        var work = new BookChapterExecutionService.Work(claim, binding, mock(BookCreationSnapshot.class));

        service.record(work, com.linpj.novel.create.module.creation.pipeline.model.StageCode.CONTEXT, 1,
                java.util.Map.of("agent", "writer"), 12L, null, null);

        verify(storage).insertArtifact(anyLong(), anyLong(), anyString(),
                eq(com.linpj.novel.create.module.creation.pipeline.model.StageCode.CONTEXT.name()),
                org.mockito.ArgumentMatchers.anyInt(), anyString(), org.mockito.ArgumentMatchers.anyInt());
        verify(storage, never()).recordStage(anyLong(), anyString(), anyInt());
    }
}
