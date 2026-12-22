package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.module.creation.mapper.BookCreationRecoveryMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRecoveryMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookCreationRecoveryMapper.Task;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class BookCreationRecoveryTest {
    /**
     * 记录每一项是否被包在事务里执行；模拟 @Transactional(MANDATORY) 的 outbox/唤醒：
     * 不在事务内调用会抛出与线上一致的 IllegalTransactionStateException 文案。
     */
    private static final class TrackingTransactions implements TransactionOperations {
        private boolean active;
        private int executed;

        @Override
        public <T> T execute(TransactionCallback<T> action) throws TransactionException {
            executed++;
            boolean previous = active;
            active = true;
            try {
                return action.doInTransaction(new SimpleTransactionStatus());
            } finally {
                active = previous;
            }
        }

        void requireActive() {
            if (!active) {
                throw new IllegalStateException(
                        "No existing transaction found for transaction marked with propagation 'mandatory'");
            }
        }
    }

    @Test
    void multipleItemsRunInSeparateTransactions() {
        var mapper = mock(BookCreationRecoveryMapper.class);
        var execution = mock(BookCreationExecution.class);
        var wakeup = mock(BookRunWakeup.class);
        var calls = mock(com.linpj.novel.create.module.creation.mapper.BookModelCallMapper.class);
        var transactions = new TrackingTransactions();
        var coordinator = new BookCreationRecovery(mapper, execution, wakeup, calls, transactions);
        when(mapper.claimable()).thenReturn(List.of(new Task(51L, null, "BOOK_PLANNING", 0L),
                new Task(52L, 70L, "BOOK_CHAPTER", 2L)));
        when(mapper.cancelledExpired()).thenReturn(List.of(new Task(53L, 71L, "BOOK_CHAPTER", 4L)));
        when(mapper.abandonCancelled(53L, 4L)).thenAnswer(inv -> {
            transactions.requireActive();
            return 1;
        });
        when(mapper.stalledRuns()).thenReturn(List.of(new Run(73L, 12L)));
        doAnswer(inv -> {
            transactions.requireActive();
            return null;
        }).when(execution).requeue(anyLong(), any());
        doAnswer(inv -> {
            transactions.requireActive();
            return null;
        }).when(wakeup).afterChild(anyLong(), anyLong());
        doAnswer(inv -> {
            transactions.requireActive();
            return null;
        }).when(wakeup).retryTransition(anyLong(), anyLong());
        when(calls.markOrphaned()).thenAnswer(inv -> {
            transactions.requireActive();
            return 0;
        });

        assertDoesNotThrow(coordinator::recover);

        verify(execution).requeue(51L, CreationTaskKind.BOOK_PLANNING);
        verify(execution).requeue(52L, CreationTaskKind.BOOK_CHAPTER);
        verify(wakeup).afterChild(71L, 53L);
        verify(wakeup).retryTransition(73L, 12L);
        verify(calls).markOrphaned();
        // 每项一个事务：2 个可认领任务 + 1 个取消收割 + 1 个停滞唤醒 + 1 次孤儿标记
        assertEquals(5, transactions.executed);
    }

    @Test
    void reissuesEligibleEventsAndOnlyWakesACancelledRunAfterSuccessfulReap() {
        var mapper = mock(BookCreationRecoveryMapper.class);
        var execution = mock(BookCreationExecution.class);
        var wakeup = mock(BookRunWakeup.class);
        var calls = mock(com.linpj.novel.create.module.creation.mapper.BookModelCallMapper.class);
        var coordinator = new BookCreationRecovery(mapper, execution, wakeup, calls, new TrackingTransactions());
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

    @Test
    void onePoisonClaimableTaskDoesNotBlockWholeRecoveryCycle() {
        var mapper = mock(BookCreationRecoveryMapper.class);
        var execution = mock(BookCreationExecution.class);
        var wakeup = mock(BookRunWakeup.class);
        var calls = mock(com.linpj.novel.create.module.creation.mapper.BookModelCallMapper.class);
        var coordinator = new BookCreationRecovery(mapper, execution, wakeup, calls, new TrackingTransactions());
        when(mapper.claimable()).thenReturn(List.of(new Task(51L, null, "BOOK_PLANNING", 0L),
                new Task(52L, 70L, "BOOK_CHAPTER", 2L)));
        doThrow(new RuntimeException("poison task")).when(execution)
                .requeue(51L, CreationTaskKind.BOOK_PLANNING);
        when(mapper.cancelledExpired()).thenReturn(List.of(new Task(53L, 71L, "BOOK_CHAPTER", 4L)));
        when(mapper.abandonCancelled(53L, 4L)).thenReturn(1);
        when(mapper.stalledRuns()).thenReturn(List.of(new Run(73L, 12L)));

        assertDoesNotThrow(coordinator::recover);

        verify(execution).requeue(52L, CreationTaskKind.BOOK_CHAPTER);
        verify(wakeup).afterChild(71L, 53L);
        verify(wakeup).retryTransition(73L, 12L);
        verify(calls).markOrphaned();
    }

    @Test
    void reapAndWakeupFailuresAreIsolatedPerItem() {
        var mapper = mock(BookCreationRecoveryMapper.class);
        var execution = mock(BookCreationExecution.class);
        var wakeup = mock(BookRunWakeup.class);
        var calls = mock(com.linpj.novel.create.module.creation.mapper.BookModelCallMapper.class);
        var coordinator = new BookCreationRecovery(mapper, execution, wakeup, calls, new TrackingTransactions());
        when(mapper.claimable()).thenReturn(List.of());
        when(mapper.cancelledExpired()).thenReturn(List.of(new Task(53L, 71L, "BOOK_CHAPTER", 4L),
                new Task(54L, 72L, "BOOK_CHAPTER", 4L)));
        when(mapper.abandonCancelled(53L, 4L)).thenThrow(new RuntimeException("reap boom"));
        when(mapper.abandonCancelled(54L, 4L)).thenReturn(1);
        when(mapper.stalledRuns()).thenReturn(List.of(new Run(73L, 12L), new Run(74L, 3L)));
        doThrow(new RuntimeException("wakeup boom")).when(wakeup).retryTransition(73L, 12L);

        assertDoesNotThrow(coordinator::recover);

        verify(wakeup).afterChild(72L, 54L);
        verify(wakeup).retryTransition(74L, 3L);
        verify(calls).markOrphaned();
    }

    @Test
    void nullClaimableListDoesNotAbortCycle() {
        var mapper = mock(BookCreationRecoveryMapper.class);
        var execution = mock(BookCreationExecution.class);
        var wakeup = mock(BookRunWakeup.class);
        var calls = mock(com.linpj.novel.create.module.creation.mapper.BookModelCallMapper.class);
        var coordinator = new BookCreationRecovery(mapper, execution, wakeup, calls, new TrackingTransactions());
        when(mapper.claimable()).thenReturn(null);
        when(mapper.cancelledExpired()).thenReturn(List.of());
        when(mapper.stalledRuns()).thenReturn(List.of());

        assertDoesNotThrow(coordinator::recover);
        verify(calls).markOrphaned();
    }
}