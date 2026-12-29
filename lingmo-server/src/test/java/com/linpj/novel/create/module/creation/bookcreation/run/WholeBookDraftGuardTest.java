package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline.DraftRef;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WholeBookDraftGuardTest {

    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final WholeBookDraftGuard guard = new WholeBookDraftGuard(runs);

    private static BookCreationRunMapper.Run run(long id, String baseline) {
        return new BookCreationRunMapper.Run(id, 24L, 25L, 4L, null, "WORKFLOW", "STANDARD", 5, 7,
                baseline, "{}", "NEEDS_ATTENTION", 22L, false, true, null, null, "fp");
    }

    @Test
    void blockedWhenDraftIsReferencedByFrozenBaselinePrefix() {
        var baseline = new BookContinuationBaseline(5, List.of(
                new DraftRef(60L, 1, 1), new DraftRef(61L, 2, 1), new DraftRef(62L, 3, 1), new DraftRef(65L, 4, 2)), List.of());
        when(runs.frozenRuns(24L)).thenReturn(List.of(run(26L, JsonUtil.toJson(baseline))));

        String reason = guard.blockReason(24L, 60L);

        assertTrue(reason.contains("第 1 章"));
        assertTrue(reason.contains("整书任务 #26"));
        assertTrue(reason.contains("重建任务"));
        assertNull(guard.blockReason(24L, 74L), "已采用的第 5 章不在基线前缀冻结范围内");
    }

    @Test
    void allowsDraftWhenNoActiveFrozenRunExists() {
        when(runs.frozenRuns(24L)).thenReturn(List.of());
        assertNull(guard.blockReason(24L, 60L));
    }

    @Test
    void ignoresMalformedBaselineInsteadOfBlockingSaves() {
        when(runs.frozenRuns(24L)).thenReturn(List.of(run(27L, "not-json")));
        assertNull(guard.blockReason(24L, 60L));
    }
}
