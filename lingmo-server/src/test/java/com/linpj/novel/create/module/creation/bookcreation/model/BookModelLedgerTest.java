package com.linpj.novel.create.module.creation.bookcreation.model;

import com.linpj.novel.create.common.config.properties.PipelineBudgetProperties;
import com.linpj.novel.create.module.creation.mapper.BookModelCallMapper;
import com.linpj.novel.create.module.creation.mapper.BookPlanMapper;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatResponse;

import java.net.SocketTimeoutException;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BookModelLedgerTest {
    private final BookModelCallMapper calls = mock(BookModelCallMapper.class);
    private final BookPlanMapper books = mock(BookPlanMapper.class);
    private final PipelineBudgetProperties budget = new PipelineBudgetProperties();
    private final BookExecutionClaim claim = new BookExecutionClaim(71, 8, 12, 2, "{}", 31L);

    @Test
    void heldAndUncertainUsageCannotBeSpentAgain() {
        when(books.lockBook(8L)).thenReturn(8L);
        when(calls.lockExecution(8L, 71L, 2L)).thenReturn(71L);
        budget.getBook().setMaxTokens(100L);
        when(calls.chargedOrHeld(8L)).thenReturn(81L);
        var ledger = new BookModelLedger(calls, books, budget, 20);
        var failure = assertThrows(BookModelFailure.class,
                () -> new BookModelCalls(ledger).execute(claim, "WRITING:1", () -> fail("invoked the model")));
        assertEquals(BookModelFailure.Kind.BUDGET, failure.kind());
        verify(calls, never()).reserve(anyString(), anyLong(), anyLong(), anyString(), anyLong(), anyLong());
    }

    @Test
    void savedRetryTimeSurvivesRestartAndStopsPrematureCalls() {
        var now = Instant.parse("2026-12-04T07:30:00Z");
        when(books.lockBook(8L)).thenReturn(8L);
        when(calls.lockExecution(8L, 71L, 2L)).thenReturn(71L);
        when(calls.latest(71L, "CRITIC:1"))
                .thenReturn(new BookModelCallMapper.Attempt("RATE_LIMIT", now.plusSeconds(8)));
        var ledger = new BookModelLedger(calls, books, budget, 20);
        var failure = assertThrows(BookModelFailure.class, () -> ledger.reserve(claim, "CRITIC:1", now));
        assertEquals(now.plusSeconds(8), failure.scheduledAt());
        verify(calls, never()).reserve(anyString(), anyLong(), anyLong(), anyString(), anyLong(), anyLong());
    }

    @Test
    void repeatedLostResponsesStopRecoveryEvenWhenTheBookHasNoTokenCeiling() {
        when(books.lockBook(8L)).thenReturn(8L);
        when(calls.lockExecution(8L, 71L, 2L)).thenReturn(71L);
        when(calls.failedOrInterruptedCalls(71L, "CRITIC:1")).thenReturn(4L);
        budget.getBook().setMaxTokens(0L);
        var ledger = new BookModelLedger(calls, books, budget, 20);
        var failure = assertThrows(BookModelFailure.class, () -> ledger.reserve(claim, "CRITIC:1", Instant.now()));
        assertEquals(BookModelFailure.Kind.TIMEOUT, failure.kind());
        assertNull(failure.scheduledAt());
        verify(calls, never()).reserve(anyString(), anyLong(), anyLong(), anyString(), anyLong(), anyLong());
    }

    @Test
    void timeoutKeepsHoldAndSuccessUsesOnlyProviderTotals() {
        var ledger = mock(BookModelLedger.class);
        var metered = new BookModelCalls(ledger);
        var write = new BookModelLedger.Reservation("write", 8, 0);
        var review = new BookModelLedger.Reservation("review", 8, 3);
        when(ledger.reserve(eq(claim), eq("WRITING:1"), any())).thenReturn(write);
        when(ledger.reserve(eq(claim), eq("CRITIC:1"), any())).thenReturn(review);
        assertEquals("draft", metered.execute(claim, "WRITING:1", () -> {
            BookModelUsage.current().observe(new ChatResponse(List.of(),
                    ChatResponseMetadata.builder().usage(new DefaultUsage(125, 30, 155)).build()));
            return "draft";
        }));
        verify(ledger).settle(write, new BookModelUsage.Tokens(125L, 30L, 155L), null);
        var failure = assertThrows(BookModelFailure.class, () -> metered.execute(claim, "CRITIC:1",
                () -> { throw new IllegalStateException(new SocketTimeoutException()); }));
        assertNull(failure.scheduledAt());
        assertTrue(failure.uncertain());
        verify(ledger).settle(review, null, failure);
        assertNull(BookModelUsage.current());
    }
}
