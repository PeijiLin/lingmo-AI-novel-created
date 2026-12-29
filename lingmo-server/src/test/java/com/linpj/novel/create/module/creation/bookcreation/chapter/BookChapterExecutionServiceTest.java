package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.messaging.consumer.BookChapterConsumer;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService.CandidateOutcome;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult.SafetyDisposition;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.security.InputGuard;
import com.linpj.novel.create.module.creation.security.SafetyAuditService;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.Map;
import java.util.UUID;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import java.util.List;

import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookAgentStrictOutcomes;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseHeartbeat;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelCalls;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;

class BookChapterExecutionServiceTest {
    private static final long TASK = 31L;
    private static final long RUN = 10L;
    private static final String FINGERPRINT = "a".repeat(64);
    private static final UUID KEY = UUID.fromString("980f61b9-9578-43b8-811f-84390ea3fb42");
    private static final CreationTaskKind KIND = CreationTaskKind.BOOK_CHAPTER;

    private final BookChapterExecutionMapper storage = mock(BookChapterExecutionMapper.class);
    private final BookCreationContextService inputs = mock(BookCreationContextService.class);
    private final BookCreationExecution executions = mock(BookCreationExecution.class);
    private final BookRunWakeup wakeup = mock(BookRunWakeup.class);
    private final AuthorRequestService authorRequests = mock(AuthorRequestService.class);
    private final com.linpj.novel.create.module.creation.service.CostLedgerService costLedgerService =
            mock(com.linpj.novel.create.module.creation.service.CostLedgerService.class);
    private final BookChapterExecutionService service = new BookChapterExecutionService(storage, inputs, executions, wakeup, authorRequests,
            mock(com.linpj.novel.create.module.creation.mapper.BookDependencyMapper.class), costLedgerService);
    private final BookChapterExecutionService.Binding binding =
            new BookChapterExecutionService.Binding(RUN, KEY, 1, 22L, FINGERPRINT);
    private final BookExecutionClaim claim = new BookExecutionClaim(TASK, 8L, 13L, 2L, JsonUtil.toJson(binding), RUN);

    @Test
    void dispatchReturnsSameExecutionAndFrozenInputsForDuplicateAttempt() {
        var fresh = item(0, null);
        when(inputs.lockConfirmedItem(RUN, KEY)).thenReturn(fresh, item(1, TASK));
        when(inputs.freeze(fresh)).thenReturn(new BookCreationContextService.Frozen(22L, FINGERPRINT));
        when(inputs.load(22L, FINGERPRINT, RUN, KEY, 8L, 13L)).thenReturn(snapshotWithQuality(null));
        when(executions.enqueue(13L, RUN, KIND, CreationMode.STANDARD,
                "book-chapter:" + RUN + ":" + KEY + ":1", binding)).thenReturn(TASK);
        when(storage.bindAttempt(RUN, KEY.toString(), 0, 1, TASK)).thenReturn(1);
        when(storage.chapterParams(TASK)).thenReturn(claim.params());

        assertEquals(TASK, service.dispatch(RUN, KEY, 1));
        assertEquals(TASK, service.dispatch(RUN, KEY, 1));

        verify(inputs).freeze(fresh);
        verify(executions).enqueue(13L, RUN, KIND, CreationMode.STANDARD, "book-chapter:" + RUN + ":" + KEY + ":1", binding);
    }

    @Test
    void dispatchEnqueuesThePromotedChapterQualityFromTheFrozenCard() {
        var fresh = item(0, null);
        when(inputs.lockConfirmedItem(RUN, KEY)).thenReturn(fresh);
        when(inputs.freeze(fresh)).thenReturn(new BookCreationContextService.Frozen(22L, FINGERPRINT));
        when(inputs.load(22L, FINGERPRINT, RUN, KEY, 8L, 13L)).thenReturn(snapshotWithQuality(CreationMode.REFINED));
        when(executions.enqueue(13L, RUN, KIND, CreationMode.REFINED,
                "book-chapter:" + RUN + ":" + KEY + ":1", binding)).thenReturn(TASK);
        when(storage.bindAttempt(RUN, KEY.toString(), 0, 1, TASK)).thenReturn(1);

        assertEquals(TASK, service.dispatch(RUN, KEY, 1));

        verify(executions).enqueue(13L, RUN, KIND, CreationMode.REFINED, "book-chapter:" + RUN + ":" + KEY + ":1", binding);
    }

    private static BookCreationSnapshot snapshotWithQuality(CreationMode quality) {
        var card = new com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard(
                KEY, "标题", "目标", "转折", 1800, null, quality);
        return new BookCreationSnapshot(1, RUN, 8L, 13L, 3L, KEY, 1, 1, card, null, null, null, null,
                List.of(), null, List.of(), List.of(), List.of(), null, List.of(), false);
    }

    @Test
    void workerDoesNotRunModelOnDuplicateDeliveryOrInvalidSnapshot() {
        var pipeline = mock(CreationPipelineService.class);
        var worker = new BookChapterWorker(service, pipeline, new InputGuard(), mock(SafetyAuditService.class),
                mock(BookLeaseHeartbeat.class), mock(BookModelCalls.class), mock(AuthorRequestService.class));
        when(executions.claim(TASK, KIND)).thenReturn(null, null, claim);
        String error = "无效快照";
        when(inputs.load(22L, FINGERPRINT, RUN, KEY, 8L, 13L))
                .thenThrow(BookCreationContextService.conflict(error));
        when(executions.fail(TASK, KIND, 2L, error)).thenReturn(true);

        worker.process(TASK);
        worker.process(TASK);
        worker.process(TASK);

        verify(executions).fail(TASK, KIND, 2L, error);
        verify(wakeup).afterChild(RUN, TASK);
        verifyNoInteractions(pipeline);
    }

    @Test
    void askHumanSuspendsTheChapterAndPersistsAPersistentRequest() {
        when(storage.lockLease(TASK, 2L, RUN, KEY.toString(), 1, 22L, FINGERPRINT)).thenReturn(1L);
        var work = new BookChapterExecutionService.Work(claim, binding, null);
        var waiting = new BookAgentStrictOutcomes.WaitingAuthorException("是否保留？", "req-1", "WRITER",
                "WRITING:1", 3);

        service.suspend(work, waiting);

        verify(authorRequests).createFromChapter(RUN, TASK, KEY.toString(), 1, 22L, waiting);
        verify(executions).expireLease(claim);
        verify(storage, never()).insertCandidate(anyLong(), anyString(), anyInt(), anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void wrongRunIsRejectedBeforeSnapshotRead() {
        var otherRun = new BookExecutionClaim(TASK, 8L, 13L, 2L, claim.params(), RUN + 1);
        assertThrows(BusinessException.class, () -> service.load(otherRun));
        verifyNoInteractions(inputs);
    }

    @Test
    void leaseFenceProtectsArtifactsCheckpointsAndFinalSelection() {
        when(storage.lockLease(TASK, 2L, RUN, KEY.toString(), 1, 22L, FINGERPRINT)).thenReturn(null);
        var work = new BookChapterExecutionService.Work(claim, binding, null);

        assertThrows(BookLeaseLost.class, () ->
                service.record(work, StageCode.WRITING, 1, Map.of("text", "正文"), 12L, "正文", "input"));
        assertThrows(BookLeaseLost.class, () -> service.finish(work, outcome()));

        verify(storage, never()).insertArtifact(anyLong(), anyLong(), anyString(), anyString(), anyInt(), anyString(), anyInt());
        verify(storage, never()).upsertCheckpoint(anyLong(), anyLong(), anyString(), anyString(), anyString(), anyString(), anyInt());
        verify(storage, never()).insertCandidate(anyLong(), anyString(), anyInt(), anyLong(), anyLong(), anyString(), anyString());
        verifyNoInteractions(executions);
    }

    @Test
    void restoredCheckpointUsesCurrentClaimAndFrozenFingerprint() {
        when(storage.lockLease(TASK, 2L, RUN, KEY.toString(), 1, 22L, FINGERPRINT)).thenReturn(TASK);
        when(storage.checkpoint(TASK, 2L, FINGERPRINT, "WRITING", 1, "WRITING:1", "dependency"))
                .thenReturn(new BookChapterExecutionMapper.Checkpoint("{\"text\":\"正文\"}", "verified"));
        when(storage.recordedTokens(TASK)).thenReturn(75L);
        var work = new BookChapterExecutionService.Work(claim, binding, null);

        assertEquals("verified", service.checkpoint(work, StageCode.WRITING, 1, "dependency").checkedHash());
        assertEquals(75, service.recordedTokens(work));
    }

    @Test
    void failedFinalResultWriteRollsBackCandidateTransaction() {
        var work = new BookChapterExecutionService.Work(claim, binding, null);
        var outcome = outcome();
        when(storage.lockLease(TASK, 2L, RUN, KEY.toString(), 1, 22L, FINGERPRINT)).thenReturn(TASK);
        when(storage.insertCandidate(RUN, KEY.toString(), 1, TASK, 22L, outcome.result().text(),
                JsonUtil.toJson(outcome.result().reviewReport()))).thenReturn(1);
        when(storage.recordUsage(TASK, false, 0L)).thenReturn(1);
        doThrow(new IllegalStateException("result write failed")).when(executions).complete(TASK, KIND, 2L, outcome.result());
        var manager = mock(PlatformTransactionManager.class);
        var transaction = new SimpleTransactionStatus();
        when(manager.getTransaction(any(TransactionDefinition.class))).thenReturn(transaction);
        var proxy = new ProxyFactory(service);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        var transactional = (BookChapterExecutionService) proxy.getProxy();

        assertThrows(IllegalStateException.class, () -> transactional.finish(work, outcome));

        var calls = inOrder(manager, storage, executions);
        calls.verify(manager).getTransaction(any(TransactionDefinition.class));
        calls.verify(storage).insertCandidate(RUN, KEY.toString(), 1, TASK, 22L, outcome.result().text(),
                JsonUtil.toJson(outcome.result().reviewReport()));
        calls.verify(executions).complete(TASK, KIND, 2L, outcome.result());
        calls.verify(manager).rollback(transaction);
        verify(manager, never()).commit(any());
        verifyNoInteractions(wakeup);
    }

    @Test
    void failedParentWakeupRollsBackCandidateAndTaskCompletion() {
        var work = new BookChapterExecutionService.Work(claim, binding, null);
        var outcome = outcome();
        when(storage.lockLease(TASK, 2L, RUN, KEY.toString(), 1, 22L, FINGERPRINT)).thenReturn(TASK);
        when(storage.insertCandidate(RUN, KEY.toString(), 1, TASK, 22L, outcome.result().text(),
                JsonUtil.toJson(outcome.result().reviewReport()))).thenReturn(1);
        when(storage.recordUsage(TASK, false, 0L)).thenReturn(1);
        doThrow(new IllegalStateException("outbox write failed")).when(wakeup).afterChild(RUN, TASK);
        var manager = mock(PlatformTransactionManager.class);
        var transaction = new SimpleTransactionStatus();
        when(manager.getTransaction(any(TransactionDefinition.class))).thenReturn(transaction);
        var proxy = new ProxyFactory(service);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));

        assertThrows(IllegalStateException.class,
                () -> ((BookChapterExecutionService) proxy.getProxy()).finish(work, outcome));

        var calls = inOrder(executions, wakeup, manager);
        calls.verify(executions).complete(TASK, KIND, 2L, outcome.result());
        calls.verify(wakeup).afterChild(RUN, TASK);
        calls.verify(manager).rollback(transaction);
        verify(manager, never()).commit(any());
    }

    @Test
    void consumerRetriesPersistenceFailureAndAcknowledgesCompletedRedelivery() {
        var worker = mock(BookChapterWorker.class);
        var consumer = new BookChapterConsumer(worker);
        var acknowledgment = mock(Acknowledgment.class);
        String envelope = """
                {"eventType":"BOOK_CHAPTER","payload":{"taskId":31}}
                """;
        doThrow(new TransactionSystemException("commit result unknown")).doNothing().when(worker).process(TASK);

        consumer.onMessage(envelope, acknowledgment);
        consumer.onMessage(envelope, acknowledgment);

        var calls = inOrder(acknowledgment);
        calls.verify(acknowledgment).nack(Duration.ofSeconds(15));
        calls.verify(acknowledgment).acknowledge();
        calls.verifyNoMoreInteractions();
    }

    @Test
    void recordAndFinishPublishStageAndChapterDoneEvents() {
        var publisher = mock(com.linpj.novel.create.module.creation.bookcreation.run.BookRunEventPublisher.class);
        service.setEventPublisher(publisher);
        var snapshot = snapshotWithQuality(CreationMode.STANDARD);
        var work = new BookChapterExecutionService.Work(claim, binding, snapshot);
        var outcome = outcome();
        when(storage.lockLease(TASK, 2L, RUN, KEY.toString(), 1, 22L, FINGERPRINT)).thenReturn(TASK);
        when(storage.insertArtifact(eq(TASK), eq(2L), eq(FINGERPRINT), anyString(), anyInt(), anyString(), anyInt()))
                .thenReturn(1);
        when(storage.recordStage(eq(TASK), anyString(), anyInt())).thenReturn(1);
        when(storage.insertCandidate(RUN, KEY.toString(), 1, TASK, 22L, outcome.result().text(),
                JsonUtil.toJson(outcome.result().reviewReport()))).thenReturn(1);
        when(storage.recordUsage(TASK, false, 0L)).thenReturn(1);

        service.record(work, StageCode.CONTEXT, 0, Map.of("ok", true), 0L, null, null);
        verify(publisher, never()).publishStage(anyLong(), anyString(), anyInt(), eq("CONTEXT"), anyString(), anyInt());

        service.record(work, StageCode.CRITIC, 2, Map.of("score", 8), 55L, null, null);
        verify(publisher).publishStage(RUN, KEY.toString(), 1, "CRITIC", "COMPLETED", 2);

        service.finish(work, outcome);
        verify(publisher).publishChapterDone(RUN, KEY.toString(), 1, "READY", null,
                com.linpj.novel.create.common.utils.ChapterText.countWords(outcome.result().text()));
    }

    private static CandidateOutcome outcome() {
        var review = new ReviewReport();
        review.setApproved(true);
        var result = new PipelineFinalResult("最终选中的正文", StageCode.WRITING.name(), 2, review, SafetyDisposition.PASSED);
        return new CandidateOutcome(result, new StageUsage(), false);
    }

    private static BookChapterExecutionMapper.Item item(int attempt, Long task) {
        return new BookChapterExecutionMapper.Item(RUN, 8L, 13L, 3L, KEY.toString(),
                1, 1800, attempt, task, null, null, null, null, null, null);
    }
}
