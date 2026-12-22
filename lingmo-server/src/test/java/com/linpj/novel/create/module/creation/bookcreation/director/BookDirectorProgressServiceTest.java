package com.linpj.novel.create.module.creation.bookcreation.director;

import com.linpj.novel.create.common.config.properties.BookDirectorProperties;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper.Row;
import com.linpj.novel.create.module.creation.mapper.BookModelCallMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class BookDirectorProgressServiceTest {
    private static final long RUN_ID = 31;

    private final BookDirectorDecisionMapper decisions = mock(BookDirectorDecisionMapper.class);
    private final BookModelCallMapper calls = mock(BookModelCallMapper.class);
    private final BookDirectorProperties properties = new BookDirectorProperties();
    private final BookDirectorProgressService progress =
            new BookDirectorProgressService(decisions, calls, properties);

    @Test
    void emptyLedgerHasNoViolation() {
        when(decisions.listByRun(RUN_ID, 7)).thenReturn(List.of());
        assertNull(progress.violation(RUN_ID));
    }

    @Test
    void threeIdenticalActionsTripTheRepeatBreaker() {
        when(decisions.listByRun(RUN_ID, 7)).thenReturn(List.of(
                row("DISPATCHED", "GENERATE_NEXT", "k1", "{\"a\":1}"),
                row("DISPATCHED", "GENERATE_NEXT", "k1", "{\"a\":1}"),
                row("DISPATCHED", "GENERATE_NEXT", "k1", "{\"a\":1}")));

        assertNotNull(progress.violation(RUN_ID));
    }

    @Test
    void mixedActionsDoNotTripTheRepeatBreaker() {
        when(decisions.listByRun(RUN_ID, 7)).thenReturn(List.of(
                row("DISPATCHED", "GENERATE_NEXT", "k2", null),
                row("DISPATCHED", "GENERATE_NEXT", "k1", null),
                row("APPLIED", "REFINE_CHAPTER", "k1", "{\"objective\":\"x\"}")));

        assertNull(progress.violation(RUN_ID));
    }

    @Test
    void obsoleteRowsAreAuditOnlyInTheSignatureSequence() {
        when(decisions.listByRun(RUN_ID, 7)).thenReturn(List.of(
                row("DISPATCHED", "GENERATE_NEXT", "k1", null),
                row("OBSOLETE", "GENERATE_NEXT", "k1", null),
                row("DISPATCHED", "GENERATE_NEXT", "k1", null),
                row("DISPATCHED", "GENERATE_NEXT", "k1", null)));

        assertNotNull(progress.violation(RUN_ID));
    }

    @Test
    void twoConsecutiveFailuresTrip() {
        when(decisions.listByRun(RUN_ID, 7)).thenReturn(List.of(
                row("FAILED", "UNKNOWN", null, null),
                row("REJECTED", "GENERATE_NEXT", "k1", null)));

        assertNotNull(progress.violation(RUN_ID));
    }

    @Test
    void aSingleFailureDoesNotTrip() {
        when(decisions.listByRun(RUN_ID, 7)).thenReturn(List.of(
                row("FAILED", "UNKNOWN", null, null),
                row("DISPATCHED", "GENERATE_NEXT", "k1", null)));

        assertNull(progress.violation(RUN_ID));
    }

    @Test
    void directorTokenCapIsEnforcedOnlyWhenConfigured() {
        when(decisions.listByRun(RUN_ID, 7)).thenReturn(List.of());
        when(calls.directorUsage(RUN_ID)).thenReturn(5_000L);

        // 默认 480k：小额用量不触发
        assertNull(progress.violation(RUN_ID));

        // 0 = 不设独立上限（沿用整书预算）
        properties.setMaxTokensPerRun(0);
        assertNull(progress.violation(RUN_ID));

        properties.setMaxTokensPerRun(5_000);
        assertNotNull(progress.violation(RUN_ID));
    }

    private static Row row(String status, String action, String target, String payload) {
        return new Row(1L, RUN_ID, 1, 71L, "a0c6b43b-14e1-4b05-8a99-1817d479bb68", action, target,
                null, null, null, "理由", "[]", payload, "a".repeat(64), 7, status,
                null, null, null, null, null, Instant.now());
    }
}
