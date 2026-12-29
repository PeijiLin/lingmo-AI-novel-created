package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuity;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuityService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookAgentStrictOutcomes;
import com.linpj.novel.create.module.creation.bookcreation.director.BookDirectorContextService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookDirectorRoundService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookDirectorWorker;
import com.linpj.novel.create.module.creation.bookcreation.director.BookPendingService;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationAction;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorDecision;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorTaskParams;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelCalls;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.mapper.AuthorRequestMapper;
import com.linpj.novel.create.module.creation.mapper.BookContinuityMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.CandidateReview;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Chapter;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper;
import com.linpj.novel.create.module.creation.mapper.BookModelCallMapper;
import com.linpj.novel.create.module.creation.mapper.BookPlanMapper;
import com.linpj.novel.create.module.creation.mapper.BookSettlementMapper;
import com.linpj.novel.create.module.creation.mapper.DialogueMessageMapper;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.module.creation.pipeline.model.Issue;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pojo.BookCreationAuthorRequestReply;
import com.linpj.novel.create.module.creation.pojo.BookCreationIssueResolveRequest;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunRequest.Transition;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunVo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static com.linpj.novel.create.module.creation.bookcreation.run.BookCreationRunService.Operation.PAUSE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 整书运行轻量问题摘要、批处理聚合与生命周期事件发布测试。 */
class BookCreationRunSummaryTest {
    private static final long BOOK_ID = 8L;
    private static final long RUN_ID = 31L;
    private static final UUID CH1 = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID CH2 = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID CH3 = UUID.fromString("33333333-3333-4333-8333-333333333333");

    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookPlanMapper plans = mock(BookPlanMapper.class);
    private final CreateBookMapper drafts = mock(CreateBookMapper.class);
    private final BookCreationContextService inputs = mock(BookCreationContextService.class);
    private final BookRunWakeup wakeup = mock(BookRunWakeup.class);
    private final BookRunAdvancer advancer = mock(BookRunAdvancer.class);
    private final BookModelCallMapper calls = mock(BookModelCallMapper.class);
    private final BookContinuityService continuity = mock(BookContinuityService.class);
    private final BookRunRevisionService revisions = mock(BookRunRevisionService.class);
    private final BookDirectorDecisionMapper decisions = mock(BookDirectorDecisionMapper.class);
    private final BookPendingService pending = mock(BookPendingService.class);
    private final BookSettlementMapper settlements = mock(BookSettlementMapper.class);
    private final BookCreationRunService service = new BookCreationRunService(
            runs, plans, drafts, new BookCreationPolicyResolver(false), inputs, advancer, wakeup,
            calls, continuity, revisions, decisions, pending, settlements);

    @AfterEach
    void clearUser() {
        UserStatusContext.clear();
    }

    @Test
    void get_populatesPendingContinuityAndHighReviewCounts_withoutNPlusOne() {
        when(runs.find(BOOK_ID, RUN_ID)).thenReturn(run("RUNNING", 4L, null, 1, 3));
        when(calls.runUsage(RUN_ID)).thenReturn(new BookModelCallMapper.Usage(100L, 0L, 0L));
        when(calls.runWaits(RUN_ID)).thenReturn(List.of());
        when(runs.chapters(RUN_ID)).thenReturn(List.of(
                new Chapter(CH1.toString(), 1, "READY", 1, 71L, "COMPLETED", null, "CRITIC", 101L, 11L, "正文1", false, 1600),
                new Chapter(CH2.toString(), 2, "READY", 1, 72L, "COMPLETED", null, "POLISHING", 102L, 12L, "正文2", true, 1600),
                new Chapter(CH3.toString(), 3, "PENDING", 0, null, null, null, null, null, null, null, false, 1600)
        ));

        var ch1Report = new BookContinuity.Report("第1天", "摘要1", List.of(), List.of(
                new BookContinuity.Finding("k-pass", BookContinuity.Kind.LOCKED, "已通过", BookContinuity.Verdict.PASS, "ok", null),
                new BookContinuity.Finding("k-adj", BookContinuity.Kind.LOCKED, "已裁定", BookContinuity.Verdict.CONFLICT, "误报", null, true, "核对无误"),
                new BookContinuity.Finding("k-conf", BookContinuity.Kind.REVEAL, "提前揭晓", BookContinuity.Verdict.CONFLICT, "冲突", null),
                new BookContinuity.Finding("k-unk", BookContinuity.Kind.PRIOR_STATE, "状态不明", BookContinuity.Verdict.UNKNOWN, "待核验", null)
        ), List.of());
        var ch2Report = new BookContinuity.Report("第2天", "摘要2", List.of(), List.of(
                new BookContinuity.Finding("k2-pass", BookContinuity.Kind.REQUIRED_EVENT, "已发生", BookContinuity.Verdict.PASS, "ok", null)
        ), List.of());
        when(continuity.chapters(RUN_ID)).thenReturn(List.of(
                new BookContinuityMapper.Current(101L, RUN_ID, BOOK_ID, 12L, CH1.toString(), 1, 11L, "fp1", "正文1",
                        81L, "COMPLETED", null, null, null, JsonUtil.toJson(ch1Report), null),
                new BookContinuityMapper.Current(102L, RUN_ID, BOOK_ID, 12L, CH2.toString(), 1, 12L, "fp2", "正文2",
                        82L, "COMPLETED", null, null, null, JsonUtil.toJson(ch2Report), "{}")
        ));
        when(runs.candidateReviews(RUN_ID)).thenReturn(List.of(
                new CandidateReview(101L, JsonUtil.toJson(review("HIGH", "high", "MEDIUM", "LOW"))),
                new CandidateReview(102L, JsonUtil.toJson(review("MEDIUM", "LOW")))
        ));

        var result = service.get(BOOK_ID, RUN_ID);

        assertEquals(2, result.chapters().get(0).pendingContinuityCount());
        assertEquals(2, result.chapters().get(0).highReviewIssueCount());
        assertEquals(0, result.chapters().get(1).pendingContinuityCount());
        assertEquals(0, result.chapters().get(1).highReviewIssueCount());
        assertNull(result.chapters().get(2).pendingContinuityCount());
        assertNull(result.chapters().get(2).highReviewIssueCount());

        verify(runs, times(1)).candidateReviews(RUN_ID);
        verify(continuity, times(1)).chapters(RUN_ID);
        verify(runs, never()).candidate(anyLong(), any());

        // 既有 14 / 16 / 17 参构造器必须保持兼容且默认新字段为 null
        var legacy14 = new BookCreationRunVo.Chapter(
                CH1, 1, "READY", 1, 71L, 101L, true, 1600, 1500, null, null, null, null, null);
        var legacy16 = new BookCreationRunVo.Chapter(
                CH1, 1, "READY", 1, 71L, 101L, true, 1600, 1500, null, null, null, null, null, "STANDARD", 120L);
        var legacy17 = new BookCreationRunVo.Chapter(
                CH1, 1, "READY", 1, 71L, 101L, true, 1600, 1500, null, null, null, null, null, "STANDARD", 120L, "WRITING");
        assertNull(legacy14.pendingContinuityCount());
        assertNull(legacy14.highReviewIssueCount());
        assertNull(legacy16.pendingContinuityCount());
        assertNull(legacy16.highReviewIssueCount());
        assertNull(legacy17.pendingContinuityCount());
        assertNull(legacy17.highReviewIssueCount());
    }

    @Test
    void get_toleratesNullBatchResponsesFromMocks() {
        when(runs.find(BOOK_ID, RUN_ID)).thenReturn(run("RUNNING", 4L, null, 1, 1));
        when(calls.runUsage(RUN_ID)).thenReturn(new BookModelCallMapper.Usage(0L, 0L, 0L));
        when(calls.runWaits(RUN_ID)).thenReturn(List.of());
        when(runs.chapters(RUN_ID)).thenReturn(List.of(
                new Chapter(CH1.toString(), 1, "READY", 1, 71L, "COMPLETED", null, null, 101L, 11L, "正文1", false, 1600)
        ));
        when(continuity.chapters(RUN_ID)).thenReturn(null);
        when(runs.candidateReviews(RUN_ID)).thenReturn(null);

        var result = service.get(BOOK_ID, RUN_ID);

        assertNull(result.chapters().get(0).pendingContinuityCount());
        assertNull(result.chapters().get(0).highReviewIssueCount());
    }

    @Test
    void listPendingIssues_excludesPassedAndAdjudicatedChecks() {
        when(runs.find(BOOK_ID, RUN_ID)).thenReturn(run("NEEDS_ATTENTION", 4L, "CONTINUITY", 1, 2));
        when(runs.chapters(RUN_ID)).thenReturn(List.of(
                new Chapter(CH1.toString(), 1, "READY", 1, 71L, "COMPLETED", null, null, 101L, 11L, "正文1", false, 1600),
                new Chapter(CH2.toString(), 2, "READY", 2, 72L, "COMPLETED", null, null, 102L, 12L, "正文2", false, 1600)
        ));
        var ch2Report = new BookContinuity.Report("第2天", "摘要2", List.of(), List.of(
                new BookContinuity.Finding("c2-pass", BookContinuity.Kind.LOCKED, "通过项", BookContinuity.Verdict.PASS, "ok", null),
                new BookContinuity.Finding("c2-unk", BookContinuity.Kind.PRIOR_STATE, "前情不一致", BookContinuity.Verdict.UNKNOWN, "缺少证据", null)
        ), List.of());
        var ch1Report = new BookContinuity.Report("第1天", "摘要1", List.of(), List.of(
                new BookContinuity.Finding("c1-adj", BookContinuity.Kind.LOCKED, "已裁定项", BookContinuity.Verdict.CONFLICT, "误报", null, true, "核对误报"),
                new BookContinuity.Finding("c1-conf", BookContinuity.Kind.REVEAL, "提前揭晓秘密", BookContinuity.Verdict.CONFLICT, "正文提前说出", null)
        ), List.of());
        // 刻意倒序返回，验证服务按 chapterOrdinal 升序输出
        when(continuity.chapters(RUN_ID)).thenReturn(List.of(
                new BookContinuityMapper.Current(102L, RUN_ID, BOOK_ID, 12L, CH2.toString(), 2, 12L, "fp2", "正文2",
                        82L, "COMPLETED", null, null, null, JsonUtil.toJson(ch2Report), null),
                new BookContinuityMapper.Current(101L, RUN_ID, BOOK_ID, 12L, CH1.toString(), 1, 11L, "fp1", "正文1",
                        81L, "COMPLETED", null, null, null, JsonUtil.toJson(ch1Report), null)
        ));

        List<BookCreationRunVo.PendingIssue> issues = service.listPendingIssues(BOOK_ID, RUN_ID);

        assertEquals(2, issues.size());
        assertEquals(new BookCreationRunVo.PendingIssue(
                1, CH1, 101L, 1, "c1-conf", "REVEAL", "提前揭晓秘密", "CONFLICT", "正文提前说出"), issues.get(0));
        assertEquals(new BookCreationRunVo.PendingIssue(
                2, CH2, 102L, 2, "c2-unk", "PRIOR_STATE", "前情不一致", "UNKNOWN", "缺少证据"), issues.get(1));

        when(runs.find(BOOK_ID + 1, RUN_ID)).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.listPendingIssues(BOOK_ID + 1, RUN_ID));
    }

    @Test
    void lifecycleTransitions_publishConflictTodoChapterDoneAndRunStatus() {
        BookRunEventPublisher publisher = mock(BookRunEventPublisher.class);

        // 1) BookCreationRunService：暂停发布 run_status；null publisher 下安全无异常
        service.setEventPublisher(publisher);
        var running = run("RUNNING", 4L, "WAITING_CHILD", 1, 2);
        var pausing = run("PAUSING", 5L, "WAITING_CHILD", 1, 2);
        when(runs.lockOwned(BOOK_ID, RUN_ID)).thenReturn(running);
        when(runs.transition(RUN_ID, 4L, "PAUSING", "WAITING_CHILD", null)).thenReturn(1);
        when(runs.recordCommand(eq(RUN_ID), eq(4L), any())).thenReturn(1);
        when(runs.find(BOOK_ID, RUN_ID)).thenReturn(pausing);
        service.change(BOOK_ID, RUN_ID, PAUSE, new Transition(4L, null));
        verify(publisher).publishRunStatus(RUN_ID, "PAUSING", "WAITING_CHILD");

        // 2) BookContinuityService：ensure 触发入队发布 CONTINUITY STARTED；adjudicate 唤醒发布 run_status
        BookContinuityMapper continuityMapper = mock(BookContinuityMapper.class);
        BookCreationExecution executions = mock(BookCreationExecution.class);
        BookRunWakeup continuityWakeup = mock(BookRunWakeup.class);
        BookCreationRunMapper continuityRuns = mock(BookCreationRunMapper.class);
        var continuityService = new BookContinuityService(continuityMapper, continuityRuns, inputs, executions, continuityWakeup);
        continuityService.setEventPublisher(publisher);
        var blockedRun = run("NEEDS_ATTENTION", 4L, "CONTINUITY", 1, 1);
        var freshCandidate = new BookContinuityMapper.Current(101L, RUN_ID, BOOK_ID, 12L, CH1.toString(), 2, 11L,
                "fp1", "正文1", null, null, null, null, null, null, null);
        when(continuityRuns.chapters(RUN_ID)).thenReturn(List.of(
                new Chapter(CH1.toString(), 1, "READY", 2, 71L, "COMPLETED", null, null, 101L, 11L, "正文1", false, 1600)));
        when(continuityMapper.chapter(RUN_ID, CH1.toString())).thenReturn(freshCandidate);
        when(executions.enqueue(eq(12L), eq(RUN_ID), eq(CreationTaskKind.BOOK_EXTRACTION), eq(CreationMode.STANDARD),
                eq("book-extraction:101:0"), any())).thenReturn(90L);
        when(continuityMapper.attach(101L, null, 90L)).thenReturn(1);
        continuityService.ensure(blockedRun, CH1.toString(), 101L);
        verify(publisher).publishStage(RUN_ID, CH1.toString(), 1, "CONTINUITY", "STARTED", 2);

        var reportJson = JsonUtil.toJson(new BookContinuity.Report("第1天", "摘要", List.of(), List.of(
                new BookContinuity.Finding("c1", BookContinuity.Kind.LOCKED, "约束", BookContinuity.Verdict.UNKNOWN, "待裁定", null)
        ), List.of()));
        var reportedCandidate = new BookContinuityMapper.Current(101L, RUN_ID, BOOK_ID, 12L, CH1.toString(), 2, 11L,
                "fp1", "正文1", 90L, "COMPLETED", null, null, null, reportJson, null);
        when(continuityRuns.lockOwned(BOOK_ID, RUN_ID)).thenReturn(blockedRun);
        when(continuityMapper.chapter(RUN_ID, CH1.toString())).thenReturn(reportedCandidate);
        when(continuityMapper.updateReport(eq(101L), any())).thenReturn(1);
        when(continuityMapper.updateState(eq(101L), any())).thenReturn(1);
        when(continuityRuns.transition(RUN_ID, 4L, "QUEUED", null, null)).thenReturn(1);
        continuityService.adjudicate(BOOK_ID, RUN_ID, CH1, "c1",
                new BookCreationIssueResolveRequest(4L, 101L, 2, "核对无误"));
        verify(publisher).publishStage(RUN_ID, CH1.toString(), 1, "CONTINUITY", "COMPLETED", 2);
        verify(publisher).publishRunStatus(RUN_ID, "QUEUED", null);

        // 3) AuthorRequestService：创建章内/导演待办发布 todo；导演答复发布 run_status
        AuthorRequestMapper requestMapper = mock(AuthorRequestMapper.class);
        BookCreationRunMapper authorRuns = mock(BookCreationRunMapper.class);
        BookCreationExecution authorExecutions = mock(BookCreationExecution.class);
        BookRunWakeup authorWakeup = mock(BookRunWakeup.class);
        DialogueMessageMapper dialogueMessages = mock(DialogueMessageMapper.class);
        var authorService = new AuthorRequestService(requestMapper, authorRuns, authorExecutions, authorWakeup, dialogueMessages);
        authorService.setEventPublisher(publisher);
        var waiting = new BookAgentStrictOutcomes.WaitingAuthorException("是否保留暗线？", "req-ch-1", "WRITER", "WRITING:1", 2);
        when(requestMapper.insert(any())).thenReturn(50L);
        authorService.createFromChapter(RUN_ID, 71L, CH1.toString(), 1, 11L, waiting);
        verify(publisher).publishTodo(RUN_ID, AuthorRequestService.QUESTION, "req-ch-1", "是否保留暗线？");

        UserStatusContext.set("userId", 9L);
        String reqId = UUID.randomUUID().toString();
        var authorWaitingRun = run("WAITING_CONFIRMATION", 4L, "AUTHOR_QUESTION", 1, 1);
        var pendingRow = new AuthorRequestMapper.Row(51L, reqId, RUN_ID, 1L, "DIRECTOR", 70L, null, null, null, null,
                null, null, null, "QUESTION", "请选择方向", "fp", "PENDING", 1L, null, null, null, null, null,
                Instant.now(), null, null, true, null);
        var answeredRow = new AuthorRequestMapper.Row(51L, reqId, RUN_ID, 1L, "DIRECTOR", 70L, null, null, null, null,
                null, null, null, "QUESTION", "请选择方向", "fp", "ANSWERED", 2L, "ANSWER", "保留暗线", 9L, Instant.now(), null,
                Instant.now(), null, null, true, null);
        when(authorRuns.lockOwned(BOOK_ID, RUN_ID)).thenReturn(authorWaitingRun);
        when(requestMapper.lockPending(BOOK_ID, RUN_ID, reqId)).thenReturn(pendingRow);
        when(requestMapper.answer(51L, 1L, "ANSWER", "保留暗线", null, 9L)).thenReturn(1);
        when(authorRuns.transition(RUN_ID, 4L, "QUEUED", null, null)).thenReturn(1);
        when(requestMapper.findByRequestId(reqId)).thenReturn(answeredRow);
        authorService.respond(BOOK_ID, RUN_ID, UUID.fromString(reqId),
                new BookCreationAuthorRequestReply(1L, "ANSWER", "保留暗线", null));
        verify(publisher, times(2)).publishRunStatus(RUN_ID, "QUEUED", null);

        // 4) BookDirectorWorker：回合开始/完成/失败发布 DIRECTOR stage 事件
        BookCreationExecution directorExecutions = mock(BookCreationExecution.class);
        BookCreationRunMapper directorRuns = mock(BookCreationRunMapper.class);
        BookDirectorContextService directorContexts = mock(BookDirectorContextService.class);
        BookDirectorStrategy directorStrategy = mock(BookDirectorStrategy.class);
        BookDirectorRoundService directorRounds = mock(BookDirectorRoundService.class);
        BookLeaseHeartbeat heartbeats = mock(BookLeaseHeartbeat.class);
        BookLeaseHeartbeat.Watch watch = mock(BookLeaseHeartbeat.Watch.class);
        BookModelCalls modelCalls = mock(BookModelCalls.class);
        var worker = new BookDirectorWorker(directorExecutions, directorRuns, directorContexts,
                directorStrategy, directorRounds, heartbeats, modelCalls, authorService);
        worker.setEventPublisher(publisher);
        var decidingRun = new Run(RUN_ID, BOOK_ID, 12L, 3L, null, "AUTONOMOUS", "STANDARD", 1, 1, "{}", "{}",
                "RUNNING", 4L, true, true, "DECIDING", null, "fp", null, 7L);
        var claim = new BookExecutionClaim(75L, BOOK_ID, 12L, 1L, JsonUtil.toJson(new BookDirectorTaskParams(3, 7L)), RUN_ID);
        var decision = new BookDirectorDecision(BookCreationAction.GENERATE_NEXT, CH1, null, null, 7L, "a".repeat(64),
                null, "继续", List.of());
        when(directorExecutions.claim(75L, CreationTaskKind.BOOK_DIRECTOR)).thenReturn(claim);
        when(directorRuns.find(BOOK_ID, RUN_ID)).thenReturn(decidingRun);
        when(heartbeats.start(any())).thenReturn(watch);
        when(modelCalls.execute(eq(claim), eq("BOOK_DIRECTOR"), any())).thenAnswer(inv -> {
            Supplier<?> call = inv.getArgument(2);
            return call.get();
        });
        when(directorStrategy.next(any())).thenReturn(decision);
        worker.process(75L);
        verify(publisher).publishStage(RUN_ID, null, 0, "DIRECTOR", "STARTED", 3);
        verify(publisher).publishStage(RUN_ID, null, 0, "DIRECTOR", "COMPLETED", 3);

        when(modelCalls.execute(eq(claim), eq("BOOK_DIRECTOR"), any()))
                .thenThrow(BookModelFailure.of(BookModelFailure.Kind.AUTHENTICATION, false));
        worker.process(75L);
        verify(publisher).publishStage(RUN_ID, null, 0, "DIRECTOR", "FAILED", 3);
    }

    private static Run run(String status, long version, String waitingReason, int start, int end) {
        return new Run(RUN_ID, BOOK_ID, 12L, 3L, null, "WORKFLOW", "STANDARD", start, end, "{}", "{}",
                status, version, true, true, waitingReason, null, "fp");
    }

    private static ReviewReport review(String... severities) {
        var report = new ReviewReport();
        report.setApproved(false);
        report.setIssues(java.util.Arrays.stream(severities).map(sev -> {
            var issue = new Issue();
            issue.setSeverity(sev);
            issue.setProblem("问题-" + sev);
            return issue;
        }).toList());
        return report;
    }
}
