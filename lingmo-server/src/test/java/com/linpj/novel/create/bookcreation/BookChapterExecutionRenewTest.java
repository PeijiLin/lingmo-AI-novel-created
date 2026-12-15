package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.mapper.novel.BookChapterExecutionMapper;
import com.linpj.novel.create.pojo.pipeline.BookExecutionClaim;
import com.linpj.novel.create.worldstate.CostLedgerService;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
                mock(com.linpj.novel.create.mapper.novel.BookDependencyMapper.class),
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
}
