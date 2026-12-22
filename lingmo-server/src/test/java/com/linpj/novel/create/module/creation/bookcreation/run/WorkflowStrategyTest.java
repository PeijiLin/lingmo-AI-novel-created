package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationAction;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ChapterSlot;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.DecisionRole;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.OrdinalRange;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Phase;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Progress;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WorkflowStrategyTest {
    private static final UUID CHAPTER = UUID.fromString("241a5dfa-90dc-4da8-9cfe-70767215da21");
    private static final String FINGERPRINT = "a".repeat(64);
    private final WorkflowStrategy strategy = new WorkflowStrategy();

    @Test
    void firstTrialChoosesTheEarliestChapterAndBindsTheObservedInputs() {
        var context = context(new Progress(Phase.FIRST_TRIAL, false, false, false), new ChapterSlot(CHAPTER, 1, 1));

        var decision = strategy.next(context);

        assertEquals(BookCreationAction.GENERATE_NEXT, decision.action());
        assertEquals(CHAPTER, decision.targetChapterKey());
        assertEquals(7, decision.expectedBlackboardRevision());
        assertEquals(FINGERPRINT, decision.inputFingerprint());
        assertNull(context.executionIdentity());
    }

    @Test
    void continuationTrialCanOnlyStartAtTheFirstChapterInItsRange() {
        var range = new OrdinalRange(5, 7);
        var progress = new Progress(Phase.FIRST_TRIAL, false, false, false);
        var first = context(range, progress, new ChapterSlot(CHAPTER, 5, 1));
        var later = context(range, progress, new ChapterSlot(CHAPTER, 6, 1));

        assertEquals(CHAPTER, strategy.next(first).targetChapterKey());
        assertThrows(BusinessException.class, () -> strategy.next(later));
    }

    @ParameterizedTest
    @EnumSource(value = Phase.class, names = {"WAITING_TRIAL_CONFIRMATION", "WAITING_PREDECESSOR", "WAITING_CHILD"})
    void waitingStateDoesNotDispatchEvenWhenItKnowsTheNextChapter(Phase phase) {
        var context = context(new Progress(phase, false, true, false), new ChapterSlot(CHAPTER, 2, 1));
        assertThrows(BusinessException.class, () -> strategy.next(context));
    }

    @Test
    void finishesOnlyWithValidCandidatesContinuityAndNoHardProblems() {
        var ready = context(new Progress(Phase.RANGE_COMPLETE, true, true, false), null);
        var blocked = context(new Progress(Phase.RANGE_COMPLETE, true, true, true), null);
        var decision = strategy.next(ready);
        assertEquals(BookCreationAction.FINISH, decision.action());
        assertEquals(ready.targetRange(), decision.targetRange());
        assertThrows(BusinessException.class, () -> strategy.next(blocked));
    }

    private static BookCreationDecisionContext context(Progress progress, ChapterSlot slot) {
        return context(new OrdinalRange(1, 3), progress, slot);
    }

    private static BookCreationDecisionContext context(OrdinalRange range, Progress progress, ChapterSlot slot) {
        var policy = new BookCreationPolicyResolver(false).resolveForNewRun(BookExecutionMode.WORKFLOW, CreationMode.STANDARD);
        return new BookCreationDecisionContext(8, 31, null, DecisionRole.WORKFLOW, policy, 2, null,
                7, FINGERPRINT, range, slot, progress, 3_000L, null, null);
    }
}
