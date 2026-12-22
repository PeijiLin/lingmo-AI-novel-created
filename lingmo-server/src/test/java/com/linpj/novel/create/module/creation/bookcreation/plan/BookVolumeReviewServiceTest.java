package com.linpj.novel.create.module.creation.bookcreation.plan;

import com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeReviewService.ChapterInput;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookPlanMapper;
import com.linpj.novel.create.module.creation.mapper.BookVolumeReviewMapper;
import com.linpj.novel.create.module.creation.mapper.BookVolumeReviewMapper.Row;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.creation.pojo.BookVolumeReviewRequest;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.OrdinalRange;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.module.creation.bookcreation.model.VolumeReviewContent;
import com.linpj.novel.create.module.creation.pojo.BookVolumeReviewVo;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;

/**
 * L5 卷末审查服务：确定性预检、模型问题校验、范围解析、指纹复用与完成合并。
 */
class BookVolumeReviewServiceTest {

    private static final UUID KEY1 = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID KEY2 = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final long RUN_ID = 31L;

    private final BookVolumeReviewMapper reviews = mock(BookVolumeReviewMapper.class);
    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookPlanMapper plans = mock(BookPlanMapper.class);
    private final CreateBookMapper drafts = mock(CreateBookMapper.class);
    private final BookCreationExecution executions = mock(BookCreationExecution.class);
    private final BookRunWakeup wakeup = mock(BookRunWakeup.class);
    private final BookVolumeReviewService service = new BookVolumeReviewService(reviews, runs, plans, drafts, executions, wakeup);

    private static String stateJson(String... facts) {
        return "{\"schemaVersion\":1,\"storyTime\":\"第一夜\",\"summary\":\"本章摘要。\",\"facts\":["
                + String.join(",", facts) + "]}";
    }

    private static String fact(String kind, String subject, String detail) {
        return "{\"kind\":\"" + kind + "\",\"subject\":\"" + subject + "\",\"detail\":\"" + detail
                + "\",\"evidence\":{\"paragraph\":1,\"start\":0,\"end\":3,\"quote\":\"引文\"}}";
    }

    private static ChapterInput chapter(int ordinal, long candidateId, int target, int actual,
                                        String storyTime, String text, String state) {
        return new ChapterInput(ordinal, candidateId, 1, null, null, target, actual,
                "第" + ordinal + "章标题", "目标", "转折", storyTime, text, state);
    }

    private static Row row(String status, Long taskId, boolean scopeComplete, String digest) {
        return new Row(55L, 8L, RUN_ID, 12L, null, 1, 2, scopeComplete, "AUTHOR", null, taskId, status,
                1, "fp", digest, null, null, null, Instant.now(), Instant.now());
    }

    @Test
    void deterministicChecksFlagDeviationOpenForeshadowTimelineAndMissingContinuity() {
        var digest = List.of(
                chapter(1, 19L, 1000, 1500, "第二天", "第一章正文",
                        stateJson(fact("FORESHADOW_OPEN", "神秘来信", "来信出现"))),
                chapter(2, 20L, 2000, 1900, "第一天", "第二章正文", null));
        var issues = BookVolumeReviewService.deterministicIssues(row("GENERATING", 77L, true, "[]"), digest);
        assertEquals(List.of("PLAN_DEVIATION", "CONTINUITY_MISSING", "TIMELINE", "FORESHADOW"),
                issues.stream().map(BookVolumeReviewVo.Issue::kind).toList());
        assertEquals("WARNING", issues.get(0).severity());
        assertEquals(1, issues.get(3).chapterOrdinal());
        assertEquals("WARNING", issues.get(3).severity());

        var incomplete = BookVolumeReviewService.deterministicIssues(row("GENERATING", 77L, false, "[]"), digest);
        assertEquals("INFO", incomplete.get(3).severity());
    }

    @Test
    void resolvedForeshadowProducesNoOpenThreadIssue() {
        var digest = List.of(
                chapter(1, 19L, 2000, 1900, "第一天", "第一章正文",
                        stateJson(fact("FORESHADOW_OPEN", "神秘来信", "来信出现"))),
                chapter(2, 20L, 2000, 1900, "第二天", "第二章正文",
                        stateJson(fact("FORESHADOW_RESOLVED", "神秘来信", "寄信人揭晓"))));
        var issues = BookVolumeReviewService.deterministicIssues(row("GENERATING", 77L, true, "[]"), digest);
        assertTrue(issues.stream().noneMatch(issue -> "FORESHADOW".equals(issue.kind())));
    }

    @Test
    void modelIssuesAreValidatedQuotedAndCappedWhenUnverified() {
        var digest = List.of(
                chapter(1, 19L, 2000, 1900, "第一天", "第一章正文中有一段关键引文。", stateJson()),
                chapter(2, 20L, 2000, 1900, "第二天", "第二章正文。", stateJson()));
        var content = new VolumeReviewContent("总览", List.of(
                new VolumeReviewContent.Issue("CONFLICT", "BLOCKING", 1, List.of(), "关键引文", "已核实阻断"),
                new VolumeReviewContent.Issue("CONFLICT", "BLOCKING", 2, List.of(), "不存在的引文", "未核实"),
                new VolumeReviewContent.Issue("CONFLICT", "BLOCKING", 9, List.of(), "关键引文", "越界丢弃"),
                new VolumeReviewContent.Issue("BOGUS", "BOGUS", 1, List.of(2, 9), "关键引文", "归一化")));
        var issues = BookVolumeReviewService.validateModelIssues(row("GENERATING", 77L, true, "[]"), digest, content);
        assertEquals(3, issues.size());
        assertEquals("BLOCKING", issues.get(0).severity());
        assertTrue(issues.get(0).quoteVerified());
        assertEquals("WARNING", issues.get(1).severity());
        assertFalse(issues.get(1).quoteVerified());
        assertEquals("OTHER", issues.get(2).kind());
        assertEquals("WARNING", issues.get(2).severity());
        assertEquals(List.of(2), issues.get(2).relatedOrdinals());
    }

    private Run run(String status) {
        return new Run(RUN_ID, 8L, 12L, 3L, null, "WORKFLOW", "STANDARD", 1, 2, "{}", "{}", status, 4L,
                true, true, null, null, "fp", null, 7L);
    }

    private void stubAssembly() {
        when(runs.chapters(RUN_ID)).thenReturn(List.of(
                new BookCreationRunMapper.Chapter(KEY1.toString(), 1, "READY", 1, 70L, "COMPLETED", null, 19L, 17L, "第一章正文", true, 2000),
                new BookCreationRunMapper.Chapter(KEY2.toString(), 2, "READY", 1, 71L, "COMPLETED", null, 20L, 18L, "第二章正文", true, 2000)));
        when(runs.candidate(RUN_ID, KEY1.toString()))
                .thenReturn(new BookCreationRunMapper.Candidate(19, 1, "第一章正文", null, 17, "fp1"));
        when(runs.candidate(RUN_ID, KEY2.toString()))
                .thenReturn(new BookCreationRunMapper.Candidate(20, 1, "第二章正文", null, 18, "fp2"));
        when(reviews.cardJson(12L, 1)).thenReturn(JsonUtil.toJson(
                new ChapterCard(KEY1, "第一章", "收到信", "应验", 2000, "第一夜")));
        when(reviews.cardJson(12L, 2)).thenReturn(JsonUtil.toJson(
                new ChapterCard(KEY2, "第二章", "追查", "第二封信", 2000, "第二夜")));
        when(reviews.continuityOf(19L)).thenReturn(new BookVolumeReviewMapper.CandidateContinuity(
                stateJson(fact("EVENT", "第一封信", "预言应验")), "{}"));
        when(reviews.continuityOf(20L)).thenReturn(new BookVolumeReviewMapper.CandidateContinuity(
                stateJson(), "{}"));
        when(plans.listVolumes(12L)).thenReturn(List.of());
    }

    @Test
    void manualCreateAssemblesFreezesAndEnqueues() {
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("READY"));
        stubAssembly();
        when(reviews.insert(any())).thenReturn(55L);
        when(executions.enqueue(eq(12L), eq(RUN_ID), eq(CreationTaskKind.BOOK_REVIEW), eq(CreationMode.STANDARD),
                eq("book-review:55"), any())).thenReturn(77L);
        when(reviews.bindTask(55L, 77L)).thenReturn(1);
        when(reviews.findById(55L)).thenReturn(row("GENERATING", 77L, false, "[]"));

        var created = service.createManual(8L, RUN_ID, new BookVolumeReviewRequest(null, null, null));

        assertFalse(created.reused());
        assertEquals(77L, created.executionTaskId());
        var captor = ArgumentCaptor.forClass(BookVolumeReviewMapper.NewReview.class);
        verify(reviews).insert(captor.capture());
        assertEquals("AUTHOR", captor.getValue().initiator());
        assertEquals(1, captor.getValue().startOrdinal());
        assertEquals(2, captor.getValue().endOrdinal());
        assertEquals(1, captor.getValue().version());
    }

    @Test
    void manualCreateReusesDoneReportWhenInputsUnchanged() {
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("READY"));
        stubAssembly();
        var report = new BookVolumeReviewVo.Report("总览", List.of(), List.of(), 0, 0, 0);
        var done = new Row(54L, 8L, RUN_ID, 12L, null, 1, 2, false, "AUTHOR", null, 76L, "DONE",
                1, "fp", "[]", JsonUtil.toJson(report), null, null, Instant.now(), Instant.now());
        when(reviews.findDoneByFingerprint(eq(RUN_ID), eq(1), eq(2), anyString())).thenReturn(done);

        var created = service.createManual(8L, RUN_ID, null);

        assertTrue(created.reused());
        assertNull(created.executionTaskId());
        verify(reviews, never()).insert(any());
        verify(executions, never()).enqueue(anyLong(), any(), any(), any(), anyString(), any());
    }

    @Test
    void manualCreateRejectsActiveRunAndDuplicateGenerating() {
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("RUNNING"));
        assertThrows(BusinessException.class, () -> service.createManual(8L, RUN_ID, null));

        when(runs.lockOwned(8L, RUN_ID)).thenReturn(run("READY"));
        when(reviews.findGenerating(RUN_ID)).thenReturn(row("GENERATING", 77L, false, "[]"));
        var ex = assertThrows(BusinessException.class, () -> service.createManual(8L, RUN_ID, null));
        assertTrue(ex.getMessage().contains("正在生成"));
    }

    @Test
    void volumeScopeResolvesCompleteWhenRangeEqualsVolume() {
        var volumeKey = UUID.randomUUID();
        when(plans.listVolumes(12L)).thenReturn(List.of(new BookPlanMapper.Volume(1L, volumeKey.toString(), 1,
                1, 2, 4000, null, null, null, null, null, null, "SUMMARY", 1L)));
        stubAssembly();
        when(plans.listVolumes(12L)).thenReturn(List.of(new BookPlanMapper.Volume(1L, volumeKey.toString(), 1,
                1, 2, 4000, null, null, null, null, null, null, "SUMMARY", 1L)));
        when(reviews.insert(any())).thenReturn(55L);
        when(executions.enqueue(anyLong(), any(), any(), any(), anyString(), any())).thenReturn(77L);
        when(reviews.bindTask(55L, 77L)).thenReturn(1);
        when(reviews.findById(55L)).thenReturn(row("GENERATING", 77L, true, "[]"));

        var created = service.createForDirector(run("RUNNING"), new OrdinalRange(1, 2), "action-1");

        assertFalse(created.reused());
        var captor = ArgumentCaptor.forClass(BookVolumeReviewMapper.NewReview.class);
        verify(reviews).insert(captor.capture());
        assertEquals("DIRECTOR", captor.getValue().initiator());
        assertEquals(volumeKey, captor.getValue().volumeKey());
        assertTrue(captor.getValue().scopeComplete());
    }

    @Test
    void manualVolumeReviewAggregatesChaptersFromEarlierRuns() {
        var volumeKey = UUID.randomUUID();
        when(runs.lockOwned(8L, RUN_ID)).thenReturn(new Run(RUN_ID, 8L, 12L, 3L, null, "WORKFLOW", "STANDARD",
                2, 2, "{}", "{}", "READY", 4L, true, true, null, null, "fp", null, 7L));
        when(plans.listVolumes(12L)).thenReturn(List.of(new BookPlanMapper.Volume(1L, volumeKey.toString(), 1,
                1, 3, 6000, null, null, null, null, null, null, "SUMMARY", 1L)));
        when(runs.chapters(RUN_ID)).thenReturn(List.of(
                new BookCreationRunMapper.Chapter(KEY2.toString(), 2, "READY", 1, 71L, "COMPLETED", null, 20L, 18L, "第二章正文", true, 2000)));
        when(runs.candidate(RUN_ID, KEY2.toString()))
                .thenReturn(new BookCreationRunMapper.Candidate(20, 1, "第二章正文", null, 18, "fp2"));
        when(reviews.cardJson(12L, 1)).thenReturn(JsonUtil.toJson(
                new ChapterCard(KEY1, "第一章", "收到信", "应验", 2000, "第一夜")));
        when(reviews.cardJson(12L, 2)).thenReturn(JsonUtil.toJson(
                new ChapterCard(KEY2, "第二章", "追查", "第二封信", 2000, "第二夜")));
        when(reviews.cardJson(12L, 3)).thenReturn(JsonUtil.toJson(
                new ChapterCard(UUID.randomUUID(), "第三章", "收束", "灯塔点亮", 2000, "第三夜")));
        when(reviews.continuityOf(20L)).thenReturn(new BookVolumeReviewMapper.CandidateContinuity(stateJson(), "{}"));
        when(drafts.selectOne(any(), eq(false))).thenReturn(
                draft(101L, 1, "第一章已采用正文"), null, draft(103L, 3, "第三章已采用正文"));
        when(reviews.insert(any())).thenReturn(55L);
        when(executions.enqueue(anyLong(), any(), any(), any(), anyString(), any())).thenReturn(77L);
        when(reviews.bindTask(55L, 77L)).thenReturn(1);
        when(reviews.findById(55L)).thenReturn(row("GENERATING", 77L, true, "[]"));

        service.createManual(8L, RUN_ID, new BookVolumeReviewRequest(volumeKey, null, null));

        var captor = ArgumentCaptor.forClass(BookVolumeReviewMapper.NewReview.class);
        verify(reviews).insert(captor.capture());
        assertEquals(1, captor.getValue().startOrdinal());
        assertEquals(3, captor.getValue().endOrdinal());
        assertTrue(captor.getValue().scopeComplete());
        assertEquals(volumeKey, captor.getValue().volumeKey());
    }

    private static CreateBook draft(long id, int number, String content) {
        CreateBook draft = new CreateBook();
        draft.setId(id);
        draft.setNumber(number);
        draft.setContent(content);
        draft.setContentRevision(2L);
        return draft;
    }

    @Test
    void finishMergesIssuesCountsAndWakesTheRun() {
        var digest = List.of(
                chapter(1, 19L, 2000, 1900, "第一夜", "第一章正文中有一段关键引文。",
                        stateJson(fact("FORESHADOW_OPEN", "神秘来信", "来信出现"))),
                chapter(2, 20L, 2000, 1900, "第二夜", "第二章正文。", stateJson()));
        when(reviews.lockById(55L)).thenReturn(row("GENERATING", 77L, true, JsonUtil.toJson(digest)));
        when(reviews.finish(eq(55L), anyString())).thenReturn(1);
        var content = new VolumeReviewContent("总览", List.of(
                new VolumeReviewContent.Issue("CONFLICT", "BLOCKING", 1, List.of(), "关键引文", "已核实"),
                new VolumeReviewContent.Issue("CONFLICT", "BLOCKING", 2, List.of(), "不存在", "未核实")));
        var claim = new BookExecutionClaim(77L, 8L, 12L, 3L, "{}", RUN_ID);

        service.finish(claim, 55L, content);

        var captor = ArgumentCaptor.forClass(String.class);
        verify(reviews).finish(eq(55L), captor.capture());
        var report = JsonUtil.fromJson(captor.getValue(), BookVolumeReviewVo.Report.class);
        assertEquals(1, report.blockingCount());
        assertEquals(2, report.warningCount());
        assertEquals(0, report.infoCount());
        assertEquals(1, report.deterministicIssues().size());
        assertEquals(2, report.modelIssues().size());
        verify(runs).bumpBlackboard(RUN_ID);
        verify(wakeup).afterChild(RUN_ID, 77L);
    }
}
