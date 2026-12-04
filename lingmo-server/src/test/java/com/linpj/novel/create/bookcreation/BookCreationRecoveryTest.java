package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.mapper.novel.BookCreationRecoveryMapper;
import com.linpj.novel.create.mapper.novel.BookCreationRecoveryMapper.Run;
import com.linpj.novel.create.mapper.novel.BookCreationRecoveryMapper.Task;
import com.linpj.novel.create.pojo.pipeline.CreationTaskKind;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.Mockito.*;

class BookCreationRecoveryTest {
    @Test
    void reissuesEligibleEventsAndOnlyWakesACancelledRunAfterSuccessfulReap() {
        var mapper = mock(BookCreationRecoveryMapper.class);
        var execution = mock(BookCreationExecution.class);
        var wakeup = mock(BookRunWakeup.class);
        var calls = mock(com.linpj.novel.create.mapper.novel.BookModelCallMapper.class);
        var coordinator = new BookCreationRecovery(mapper, execution, wakeup, calls);
        when(mapper.claimable()).thenReturn(List.of(new Task(51L, null, "BOOK_PLANNING", 0L),
                new Task(52L, 70L, "BOOK_CHAPTER", 2L)));
        when(mapper.cancelledExpired()).thenReturn(List.of(new Task(53L, 71L, "BOOK_CHAPTER", 4L),
                new Task(54L, 72L, "BOOK_CHAPTER", 4L)));
        when(mapper.abandonCancelled(53L, 4L)).thenReturn(1);
        when(mapper.stalledRuns()).thenReturn(List.of(new Run(73L, 12L)));

        coordinator.recover();

        verify(execution).requeue(51L, CreationTaskKind.BOOK_PLANNING);
        verify(execution).requeue(52L, CreationTaskKind.BOOK_CHAPTER);
        verify(wakeup).afterChild(71L, 53L);
        verify(wakeup, never()).afterChild(72L, 54L);
        verify(wakeup).retryTransition(73L, 12L);
    }
}
