package com.linpj.novel.create.module.creation.bookcreation.run;

import com.google.gson.JsonObject;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.pipeline.model.ActionReceipt;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationAction;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ChapterSlot;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.DecisionRole;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ExecutionIdentity;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.OrdinalRange;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Phase;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Progress;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorDecision;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionMode;
import com.linpj.novel.create.module.creation.bookcreation.model.BookRunPolicy.ChapterRole;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookChapterExecutionService;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeReviewService;

class BookCreationActionExecutorTest {
    private static final UUID CHAPTER = UUID.fromString("241a5dfa-90dc-4da8-9cfe-70767215da21");
    private static final UUID ACTION = UUID.fromString("a0c6b43b-14e1-4b05-8a99-1817d479bb68");
    private static final long RUN_ID = 31;
    private static final OrdinalRange RANGE = new OrdinalRange(1, 3);
    private static final String FINGERPRINT = "a".repeat(64);
    private static final ChapterSlot NEXT = new ChapterSlot(CHAPTER, 1, 2);
    private static final Progress FIRST_TRIAL = new Progress(Phase.FIRST_TRIAL, false, false, false);

    private final BookChapterExecutionService chapters = mock(BookChapterExecutionService.class);
    private final com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper cards =
            mock(com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper.class);
    private final BookCreationPolicyResolver policies = new BookCreationPolicyResolver(false);
    private final BookCreationActionValidator validator = new BookCreationActionValidator(policies,
            mock(com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.class), cards);
    private final BookCreationActionExecutor executor = new BookCreationActionExecutor(chapters,
            mock(BookRunRevisionService.class), mock(AuthorRequestService.class),
            mock(com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.class),
            mock(BookVolumeReviewService.class));

    @Test
    void dispatchesTrustedAttemptAndPreservesBothIdsOnReplays() {
        var current = context(CreationMode.STANDARD, NEXT, FIRST_TRIAL, 5_000L);
        when(chapters.dispatch(RUN_ID, CHAPTER, NEXT.nextAttempt())).thenReturn(RUN_ID);

        var action = validator.validate(current, generate(CHAPTER, 7, FINGERPRINT, null), ACTION);
        var first = executor.execute(action);
        var replay = executor.execute(action);

        assertEquals(new ActionReceipt(ACTION, RUN_ID, RUN_ID, ActionReceipt.Status.DISPATCHED), first);
        assertEquals(first, replay);
        verify(chapters, times(2)).dispatch(RUN_ID, CHAPTER, 2);
    }

    @Test
    void rejectsStaleWrongChapterAndExtraPayloadBeforeDispatch() {
        var current = context(CreationMode.STANDARD, NEXT, FIRST_TRIAL, 5_000L);
        var payload = new JsonObject();
        payload.addProperty("attempt", 99);
        var proposals = List.of(generate(CHAPTER, 6, FINGERPRINT, null),
                generate(CHAPTER, 7, "f".repeat(64), null), generate(UUID.randomUUID(), 7, FINGERPRINT, null),
                generate(CHAPTER, 7, FINGERPRINT, payload),
                new BookDirectorDecision(BookCreationAction.REFINE_CHAPTER, CHAPTER, null, null, 7,
                        FINGERPRINT, null, "细化本章场景", List.of()));
        for (var proposal : proposals) {
            assertThrows(BusinessException.class, () -> executor.execute(validator.validate(current, proposal, ACTION)));
        }
        verifyNoInteractions(chapters);
    }

    @Test
    void rejectsOutOfRangeWaitingAndExhaustedBudget() {
        var contexts = List.of(
                context(CreationMode.STANDARD, new ChapterSlot(CHAPTER, 4, 2), FIRST_TRIAL, 5_000L),
                context(CreationMode.STANDARD, new ChapterSlot(CHAPTER, 2, 1), FIRST_TRIAL, 5_000L),
                context(CreationMode.STANDARD, NEXT, new Progress(Phase.WAITING_TRIAL_CONFIRMATION, true, true, false), 5_000L),
                context(CreationMode.STANDARD, NEXT, new Progress(Phase.WAITING_PREDECESSOR, false, false, false), 5_000L),
                context(CreationMode.STANDARD, NEXT, FIRST_TRIAL, 0L));
        for (var current : contexts) {
            assertThrows(BusinessException.class, () -> executor.execute(validator.validate(current,
                    generate(CHAPTER, 7, FINGERPRINT, null), ACTION)));
        }
        verifyNoInteractions(chapters);
    }

    @ParameterizedTest
    @EnumSource(value = CreationMode.class, names = {"FAST", "REFINED", "PRECISE"})
    void rejectsQualityTiersWithoutCandidateImplementation(CreationMode quality) {
        var current = context(quality, NEXT, FIRST_TRIAL, 5_000L);
        assertThrows(BusinessException.class, () -> executor.execute(validator.validate(current,
                generate(CHAPTER, 7, FINGERPRINT, null), ACTION)));
        verifyNoInteractions(chapters);
    }

    @Test
    void refusesL2SnapshotOnL1OnlyCandidatePathAndRequiresTrustedDirectorIdentity() {
        var policy = BookCreationPolicyResolver.resolveChapterPolicy(BookExecutionMode.AUTONOMOUS, CreationMode.STANDARD,
                Set.of(ChapterRole.WRITER));
        var director = new ExecutionIdentity(RUN_ID, RUN_ID, CreationTaskKind.BOOK_DIRECTOR, 1);
        var current = new BookCreationDecisionContext(8, RUN_ID, director, DecisionRole.DIRECTOR, policy, 2, null, 7,
                FINGERPRINT, RANGE, NEXT, FIRST_TRIAL, 5_000L, null, null);
        var enabledValidator = new BookCreationActionValidator(new BookCreationPolicyResolver(true),
                mock(com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.class), cards);
        var proposal = generate(CHAPTER, 7, FINGERPRINT, null);

        assertThrows(BusinessException.class, () -> validator.validate(current, proposal, ACTION));
        assertThrows(BusinessException.class, () -> enabledValidator.validate(current, proposal, ACTION));
        var foreign = new ExecutionIdentity(RUN_ID, RUN_ID + 1, CreationTaskKind.BOOK_DIRECTOR, 1);
        assertThrows(IllegalArgumentException.class, () -> new BookCreationDecisionContext(8, RUN_ID, foreign,
                DecisionRole.DIRECTOR, policy, 2, null, 7, FINGERPRINT, RANGE, NEXT, FIRST_TRIAL, 5_000L, null, null));
        verifyNoInteractions(chapters);
    }

    @Test
    void finishRequiresTheCompleteTargetAndProducesOnlyAVerificationReceipt() {
        var finish = new BookDirectorDecision(BookCreationAction.FINISH, null, RANGE, null, 7, FINGERPRINT,
                null, "目标章节已就绪", List.of());
        var invalid = List.of(new Progress(Phase.RANGE_COMPLETE, false, true, false),
                new Progress(Phase.RANGE_COMPLETE, true, false, false), new Progress(Phase.RANGE_COMPLETE, true, true, true),
                new Progress(Phase.WAITING_TRIAL_CONFIRMATION, true, true, false));
        for (var progress : invalid) {
            assertThrows(BusinessException.class, () -> executor.execute(validator.validate(
                    context(CreationMode.STANDARD, null, progress, 0L), finish, ACTION)));
        }
        var ready = context(CreationMode.STANDARD, null, new Progress(Phase.RANGE_COMPLETE, true, true, false), 0L);
        var receipt = executor.execute(validator.validate(ready, finish, ACTION));
        assertEquals(ActionReceipt.Status.FINISH_VERIFIED, receipt.status());
        assertNull(receipt.executionTaskId());
        verifyNoInteractions(chapters);
    }

    @Test
    void allowsOnlyOneCardRefinementPerChapter() {
        var policy = BookCreationPolicyResolver.resolveChapterPolicy(BookExecutionMode.AUTONOMOUS,
                CreationMode.STANDARD, Set.of(ChapterRole.WRITER));
        var director = new ExecutionIdentity(RUN_ID, RUN_ID, CreationTaskKind.BOOK_DIRECTOR, 1);
        var current = new BookCreationDecisionContext(8, RUN_ID, director, DecisionRole.DIRECTOR, policy, 2, null, 7,
                FINGERPRINT, RANGE, new ChapterSlot(CHAPTER, 1, 1), FIRST_TRIAL, 5_000L, null, null);
        var autonomous = new BookCreationActionValidator(new BookCreationPolicyResolver(true),
                mock(com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.class), cards);
        var patch = new JsonObject();
        patch.addProperty("objective", "更具体的场景");
        var refine = new BookDirectorDecision(BookCreationAction.REFINE_CHAPTER, CHAPTER, null, null, 7,
                FINGERPRINT, patch, "细化本章场景", List.of());

        when(cards.latestCard(RUN_ID, CHAPTER.toString()))
                .thenReturn(new com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper.Card(2, "{}"));
        assertThrows(BusinessException.class, () -> autonomous.validate(current, refine, ACTION));

        when(cards.latestCard(RUN_ID, CHAPTER.toString()))
                .thenReturn(new com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper.Card(1, "{}"));
        when(chapters.refineCard(RUN_ID, CHAPTER, patch)).thenReturn(2);
        assertEquals(ActionReceipt.Status.APPLIED,
                executor.execute(autonomous.validate(current, refine, ACTION)).status());
    }

    @Test
    void mandatoryTransactionRejectsNakedCallsAndRollsBackDispatchFailure() throws SQLException {
        var current = context(CreationMode.STANDARD, NEXT, FIRST_TRIAL, 5_000L);
        var action = validator.validate(current, generate(CHAPTER, 7, FINGERPRINT, null), ACTION);
        var source = mock(DataSource.class);
        var connection = mock(Connection.class);
        when(source.getConnection()).thenReturn(connection);
        var manager = new DataSourceTransactionManager(source);
        var factory = new ProxyFactory(executor);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        var proxy = (BookCreationActionExecutor) factory.getProxy();
        assertThrows(IllegalTransactionStateException.class, () -> proxy.execute(action));
        verifyNoInteractions(chapters);

        var dispatchError = new IllegalStateException("outbox write failed");
        when(chapters.dispatch(RUN_ID, CHAPTER, 2)).thenThrow(dispatchError);
        var transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var thrown = assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(status -> proxy.execute(action)));
        assertSame(dispatchError, thrown);
        verify(connection).rollback();
    }

    private BookCreationDecisionContext context(CreationMode quality, ChapterSlot slot, Progress progress, long remaining) {
        var policy = policies.resolveForNewRun(BookExecutionMode.WORKFLOW, quality);
        return new BookCreationDecisionContext(8, RUN_ID, null, DecisionRole.WORKFLOW, policy, 2, null, 7,
                FINGERPRINT, RANGE, slot, progress, remaining, null, null);
    }

    private static BookDirectorDecision generate(UUID chapter, long revision, String fingerprint, JsonObject payload) {
        return new BookDirectorDecision(BookCreationAction.GENERATE_NEXT, chapter, null, null, revision, fingerprint,
                payload, "生成下一章", List.of());
    }
}
