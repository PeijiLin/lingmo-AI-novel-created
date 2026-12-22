package com.linpj.novel.create.module.creation.bookcreation.director;

import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationAction;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ChapterSlot;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.DecisionRole;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ExecutionIdentity;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.OrdinalRange;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Phase;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Progress;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorDecision;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorTaskParams;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationPolicyResolver;
import com.linpj.novel.create.module.creation.bookcreation.run.BookDirectorStrategy;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseHeartbeat;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelCalls;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;

public class BookDirectorWorkerTest {
    private static final UUID CHAPTER = UUID.fromString("241a5dfa-90dc-4da8-9cfe-70767215da21");
    private static final String FP = "a".repeat(64);
    private static final long RUN_ID = 31;
    private static final long TASK_ID = 71;

    private final BookCreationExecution executions = mock(BookCreationExecution.class);
    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookDirectorContextService contexts = mock(BookDirectorContextService.class);
    private final BookDirectorStrategy strategy = mock(BookDirectorStrategy.class);
    private final BookDirectorRoundService rounds = mock(BookDirectorRoundService.class);
    private final BookLeaseHeartbeat heartbeats = mock(BookLeaseHeartbeat.class);
    private final BookLeaseHeartbeat.Watch watch = mock(BookLeaseHeartbeat.Watch.class);
    private final BookModelCalls modelCalls = mock(BookModelCalls.class);
    private final AuthorRequestService authorRequests = mock(AuthorRequestService.class);
    private final BookDirectorWorker worker = new BookDirectorWorker(executions, runs, contexts, strategy, rounds,
            heartbeats, modelCalls, authorRequests);

    private final Run run = new Run(RUN_ID, 5, 12, 3, null, "AUTONOMOUS", "STANDARD", 1, 1, "{}", "{}",
            "RUNNING", 4L, true, true, "DECIDING", null, "create-fingerprint", null, 7L);
    private final BookExecutionClaim claim = new BookExecutionClaim(TASK_ID, 5, 12, 1,
            JsonUtil.toJson(new BookDirectorTaskParams(1, 7)), RUN_ID);
    private final BookCreationDecisionContext context = context();
    private final BookDirectorDecision decision = new BookDirectorDecision(BookCreationAction.GENERATE_NEXT,
            CHAPTER, null, null, 7, FP, null, "生成下一章", List.of());

    @BeforeEach
    void setUp() {
        when(runs.find(5L, RUN_ID)).thenReturn(run);
        when(contexts.assemble(run, claim, null)).thenReturn(context);
        when(strategy.next(context)).thenReturn(decision);
        when(heartbeats.start(any())).thenReturn(watch);
        when(modelCalls.execute(eq(claim), eq("BOOK_DIRECTOR"), any())).thenAnswer(invocation -> {
            Supplier<?> call = invocation.getArgument(2);
            return call.get();
        });
    }

    @Test
    void redeliveryAfterCommitDoesNotRunASecondRound() {
        when(executions.claim(TASK_ID, CreationTaskKind.BOOK_DIRECTOR)).thenReturn(claim).thenReturn(null);

        worker.process(TASK_ID);
        worker.process(TASK_ID);

        verify(rounds, times(1)).commit(claim, decision);
    }

    @Test
    void retryableModelFailureIsDeferredWithTheSameRound() {
        when(executions.claim(TASK_ID, CreationTaskKind.BOOK_DIRECTOR)).thenReturn(claim);
        var failure = BookModelFailure.of(BookModelFailure.Kind.RATE_LIMIT, false).forAttempt(1, Instant.now());
        when(modelCalls.execute(eq(claim), eq("BOOK_DIRECTOR"), any())).thenThrow(failure);

        worker.process(TASK_ID);

        verify(executions).defer(claim, CreationTaskKind.BOOK_DIRECTOR, failure);
        verify(rounds, never()).markFailure(any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void terminalModelFailureStopsTheRun() {
        when(executions.claim(TASK_ID, CreationTaskKind.BOOK_DIRECTOR)).thenReturn(claim);
        var failure = BookModelFailure.of(BookModelFailure.Kind.AUTHENTICATION, false);
        when(modelCalls.execute(eq(claim), eq("BOOK_DIRECTOR"), any())).thenThrow(failure);

        worker.process(TASK_ID);

        verify(rounds).markFailure(claim, failure.getMessage(), false);
    }

    @Test
    void inactiveRunIsDiscardedWithoutAModelCall() {
        when(executions.claim(TASK_ID, CreationTaskKind.BOOK_DIRECTOR)).thenReturn(claim);
        when(runs.find(5L, RUN_ID)).thenReturn(new Run(RUN_ID, 5, 12, 3, null, "AUTONOMOUS", "STANDARD", 1, 1,
                "{}", "{}", "PAUSED", 4L, true, true, null, null, "create-fingerprint", null, 7L));

        worker.process(TASK_ID);

        verify(rounds).discard(claim, "整书任务已不在决策中");
        verify(modelCalls, never()).execute(any(), any(), any());
    }

    private static BookCreationDecisionContext context() {
        var policy = new BookCreationPolicyResolver(true)
                .resolveForNewRun(BookExecutionMode.AUTONOMOUS, CreationMode.STANDARD);
        var identity = new ExecutionIdentity(TASK_ID, RUN_ID, CreationTaskKind.BOOK_DIRECTOR, 1);
        return new BookCreationDecisionContext(5, RUN_ID, identity, DecisionRole.DIRECTOR, policy, 2, null, 7, FP,
                new OrdinalRange(1, 1), new ChapterSlot(CHAPTER, 1, 1),
                new Progress(Phase.FIRST_TRIAL, false, false, false), 5_000L, null, null);
    }
}
