package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.mapper.BookSettlementMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;

class ChapterSettlementRebuildGateTest {

    private final BookSettlementMapper storage = mock(BookSettlementMapper.class);
    private final BookRunWakeup wakeup = mock(BookRunWakeup.class);
    private final ChapterSettlementRebuildGate gate = new ChapterSettlementRebuildGate(storage, wakeup);

    @Test
    void clearsTheMarkerAndWakesWaitingRunsWhenAllStagesAreDone() {
        when(storage.find(55L)).thenReturn(settlement("DONE", "DONE", "DONE"));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(storage.clearRebuildFrom(8L, 7)).thenReturn(1);
        when(storage.waitingRuns(8L)).thenReturn(List.of(
                new BookSettlementMapper.WaitingRun(31L, 4L)));

        gate.onProjectionComplete(55);

        verify(storage).clearRebuildFrom(8L, 7);
        verify(wakeup).afterSettlement(31L, 4L);
    }

    @Test
    void anIncompleteProjectionDoesNotClearTheMarker() {
        when(storage.find(55L)).thenReturn(settlement("DONE", "FAILED", "DONE"));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);

        gate.onProjectionComplete(55);

        verify(storage, never()).clearRebuildFrom(anyLong(), anyInt());
        verifyNoInteractions(wakeup);
    }

    @Test
    void aSupersededRowNeverClearsTheMarker() {
        when(storage.find(55L)).thenReturn(settlement("DONE", "DONE", "DONE"));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(true);

        gate.onProjectionComplete(55);

        verify(storage, never()).clearRebuildFrom(anyLong(), anyInt());
        verifyNoInteractions(wakeup);
    }

    @Test
    void aMissingRowOrStaleMarkerDoesNotWakeAnyone() {
        when(storage.find(55L)).thenReturn(null);
        gate.onProjectionComplete(55);
        verifyNoInteractions(wakeup);

        when(storage.find(56L)).thenReturn(settlement("DONE", "DONE", "DONE"));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(storage.clearRebuildFrom(8L, 7)).thenReturn(0);

        gate.onProjectionComplete(56);

        verify(storage).clearRebuildFrom(8L, 7);
        verifyNoInteractions(wakeup);
    }

    private BookSettlementMapper.Settlement settlement(String core, String rag, String wiki) {
        return new BookSettlementMapper.Settlement(55L, 8L, 51L, 2L, 7, "雾港", core, null,
                rag, 0, null, wiki, 0, null, "{}", "{}");
    }
}
