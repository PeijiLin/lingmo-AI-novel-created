package com.linpj.novel.create.module.creation.bookcreation.director;

import com.linpj.novel.create.common.config.properties.PipelineBudgetProperties;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Chapter;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper;
import com.linpj.novel.create.module.creation.mapper.BookModelCallMapper;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.AuthorReply;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Phase;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ReplyType;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationPolicyResolver;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeReviewService;

class BookDirectorContextServiceTest {
    private static final UUID FIRST = UUID.fromString("22dbbe64-7b97-40eb-8488-9e4db9ee451e");
    private static final UUID SECOND = UUID.fromString("9017eb32-dfd4-45c3-943e-7340afe46839");

    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookModelCallMapper calls = mock(BookModelCallMapper.class);
    private final BookDirectorDecisionMapper decisions = mock(BookDirectorDecisionMapper.class);
    private final PipelineBudgetProperties budget = new PipelineBudgetProperties();
    private final BookDirectorContextService contexts = new BookDirectorContextService(runs,
            new BookCreationPolicyResolver(true), calls, budget, decisions, mock(BookVolumeReviewService.class));

    private final BookExecutionClaim claim = new BookExecutionClaim(71, 5, 12, 3, "{}", 31L);

    @BeforeEach
    void setUp() {
        when(decisions.findLatest(31L)).thenReturn(null);
    }

    @Test
    void unconfirmedTrialStartsWithTheFirstChapter() {
        when(runs.chapters(31L)).thenReturn(List.of(pending(FIRST, 1)));
        var context = contexts.assemble(run(7, true, false), claim, null);

        assertEquals(Phase.FIRST_TRIAL, context.progress().phase());
        assertEquals(1, context.nextChapter().ordinal());
        assertEquals(1, context.nextChapter().nextAttempt());
        assertTrue(context.canGenerateNext());
        assertFalse(context.canFinish());
    }

    @Test
    void completedRangeWithContinuityCanFinish() {
        when(runs.chapters(31L)).thenReturn(List.of(ready(FIRST, 1, true)));
        var context = contexts.assemble(run(7, true, true), claim, null);

        assertEquals(Phase.RANGE_COMPLETE, context.progress().phase());
        assertEquals(null, context.nextChapter());
        assertTrue(context.canFinish());
    }

    @Test
    void missingPredecessorContinuityBlocksGeneration() {
        when(runs.chapters(31L)).thenReturn(List.of(ready(FIRST, 1, false), pending(SECOND, 2)));
        var context = contexts.assemble(run(7, true, true), claim, null);

        assertEquals(Phase.WAITING_PREDECESSOR, context.progress().phase());
        assertEquals(2, context.nextChapter().ordinal());
        assertFalse(context.canGenerateNext());
    }

    @Test
    void fingerprintTracksTheBasisButNotTheExecutionIdentity() {
        when(runs.chapters(31L)).thenReturn(List.of(pending(FIRST, 1)));
        String first = contexts.assemble(run(7, true, false), claim, null).inputFingerprint();
        String otherIdentity = contexts.assemble(run(7, true, false),
                new BookExecutionClaim(99, 5, 12, 8, "{}", 31L), null).inputFingerprint();
        String changedBoard = contexts.assemble(run(8, true, false), claim, null).inputFingerprint();

        assertEquals(first, otherIdentity);
        assertNotEquals(first, changedBoard);
    }

    @Test
    void fingerprintTracksAuthorOptionAndSupplementaryText() {
        when(runs.chapters(31L)).thenReturn(List.of(pending(FIRST, 1)));
        UUID requestId = UUID.fromString("a0c6b43b-14e1-4b05-8a99-1817d479bb68");
        var replyA = new AuthorReply(requestId, ReplyType.ANSWER, "补充A", "window", "改细节：从窗翻入");
        var replyB = new AuthorReply(requestId, ReplyType.ANSWER, "补充A", "unlock", "改前章设定：门未上锁");
        var replyC = new AuthorReply(requestId, ReplyType.ANSWER, "补充B", "window", "改细节：从窗翻入");
        var replyARepeat = new AuthorReply(requestId, ReplyType.ANSWER, "补充A", "window", "不同标签不参与指纹");

        String none = contexts.assemble(run(7, true, false), claim, null).inputFingerprint();
        String a = contexts.assemble(run(7, true, false), claim, replyA).inputFingerprint();
        String b = contexts.assemble(run(7, true, false), claim, replyB).inputFingerprint();
        String c = contexts.assemble(run(7, true, false), claim, replyC).inputFingerprint();
        String aRepeat = contexts.assemble(run(7, true, false), claim, replyARepeat).inputFingerprint();

        assertNotEquals(none, a);
        assertNotEquals(a, b, "选项中 id 必须改变指纹");
        assertNotEquals(a, c, "补充文字必须改变指纹");
        assertEquals(a, aRepeat);
    }

    @Test
    void roundBudgetUsesPersistedDecisions() {
        when(decisions.maxRound(31L)).thenReturn(2);
        when(decisions.countRoundsForTarget(31L, SECOND.toString())).thenReturn(7);

        assertEquals(3, contexts.nextRound(31L));
        assertTrue(contexts.roundAllowed(31L, SECOND.toString(), 8, 40));
        when(decisions.countRoundsForTarget(31L, SECOND.toString())).thenReturn(8);
        assertFalse(contexts.roundAllowed(31L, SECOND.toString(), 8, 40));
        assertFalse(contexts.roundAllowed(31L, null, 8, 2));
    }

    @Test
    void remainingTokensSubtractsChargedAndHeldBudget() {
        budget.getBook().setMaxTokens(1_000);
        when(calls.chargedOrHeld(5L)).thenReturn(400L);
        when(runs.chapters(31L)).thenReturn(List.of(pending(FIRST, 1)));

        assertEquals(600L, contexts.assemble(run(7, true, false), claim, null).remainingTokens());
    }

    private static Run run(long blackboardRevision, boolean trialEnabled, boolean trialConfirmed) {
        return new Run(31L, 5L, 12L, 3L, null, "AUTONOMOUS", "STANDARD", 1, 2, "{}", "{}", "RUNNING", 4L,
                trialEnabled, trialConfirmed, null, null, "create-fingerprint", null, blackboardRevision);
    }

    private static Chapter pending(UUID key, int ordinal) {
        return new Chapter(key.toString(), ordinal, "PENDING", 0, null, null, null, null, null, null, false, 1600);
    }

    private static Chapter ready(UUID key, int ordinal, boolean continuityReady) {
        return new Chapter(key.toString(), ordinal, "READY", 1, 71L, "COMPLETED", null, 19L, 17L,
                "候选正文", continuityReady, 1600);
    }
}
