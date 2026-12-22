package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.mapper.BookSettlementMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChapterSettlementRecoveryTest {

    @Test
    void 到期记录按序推进且单条失败不阻断批次() {
        var storage = mock(BookSettlementMapper.class);
        var settlements = mock(ChapterSettlementService.class);
        when(storage.due(20)).thenReturn(List.of(11L, 12L, 13L));
        doThrow(new IllegalStateException("暂时失败")).when(settlements).process(12L);

        new ChapterSettlementRecovery(storage, settlements).compensate();

        verify(settlements).process(11L);
        verify(settlements).process(12L);
        verify(settlements).process(13L);
    }

    @Test
    void 无到期记录时静默返回() {
        var storage = mock(BookSettlementMapper.class);
        var settlements = mock(ChapterSettlementService.class);
        when(storage.due(20)).thenReturn(List.of());

        new ChapterSettlementRecovery(storage, settlements).compensate();

        verify(settlements, org.mockito.Mockito.never()).process(org.mockito.ArgumentMatchers.anyLong());
    }
}
