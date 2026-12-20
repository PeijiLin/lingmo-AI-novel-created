package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.mapper.novel.BookChapterStudioDecisionMapper;
import com.linpj.novel.create.mapper.novel.BookChapterStudioAnnotationMapper;
import com.linpj.novel.create.mapper.novel.BookChapterMapper;
import com.linpj.novel.create.mapper.novel.BookChapterWorkingCopyMapper;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper;
import com.linpj.novel.create.mapper.novel.BookPlanMapper;
import com.linpj.novel.create.mapper.novel.BookSettlementMapper;
import com.linpj.novel.create.mapper.novel.CreateBookMapper;
import com.linpj.novel.create.pojo.dto.BookAdoptionRequest;
import com.linpj.novel.create.pojo.dto.BookCreationIssueResolveRequest;
import com.linpj.novel.create.pojo.dto.ChapterAdoptRequest;
import com.linpj.novel.create.pojo.dto.ChapterAnnotationRequest;
import com.linpj.novel.create.pojo.dto.ChapterDecisionRequest;
import com.linpj.novel.create.pojo.dto.ChapterReReviewRequest;
import com.linpj.novel.create.pojo.dto.ChapterWorkingCopyRequest;
import com.linpj.novel.create.pojo.entity.BookChapterStudioDecision;
import com.linpj.novel.create.pojo.entity.BookChapterStudioAnnotation;
import com.linpj.novel.create.pojo.entity.BookChapter;
import com.linpj.novel.create.pojo.entity.BookChapterWorkingCopy;
import com.linpj.novel.create.pojo.entity.CreateBook;
import com.linpj.novel.create.agent.CriticAgent;
import com.linpj.novel.create.pojo.pipeline.BookPlanContent;
import com.linpj.novel.create.pojo.pipeline.ChapterOutline;
import com.linpj.novel.create.pojo.pipeline.CriticContext;
import com.linpj.novel.create.pojo.pipeline.Issue;
import com.linpj.novel.create.pojo.pipeline.ReviewReport;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo;
import com.linpj.novel.create.rule.FrozenRuleFacts;
import com.linpj.novel.create.utils.JsonUtil;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChapterStudioServiceTest {

    private static final long BOOK_ID = 8;
    private static final long RUN_ID = 31;
    private static final long PLAN_ID = 7;
    private static final UUID KEY = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookPlanMapper plans = mock(BookPlanMapper.class);
    private final BookChapterWorkingCopyMapper workingCopies = mock(BookChapterWorkingCopyMapper.class);
    private final BookChapterStudioDecisionMapper decisions = mock(BookChapterStudioDecisionMapper.class);
    private final BookContinuityService continuity = mock(BookContinuityService.class);
    private final CreateBookMapper drafts = mock(CreateBookMapper.class);
    private final BookCreationContextService inputs = mock(BookCreationContextService.class);
    private final CriticAgent critic = mock(CriticAgent.class);
    private final BookAdoptionService adoption = mock(BookAdoptionService.class);
    private final BookSettlementMapper settlements = mock(BookSettlementMapper.class);
    private final BookChapterStudioAnnotationMapper annotationStore = mock(BookChapterStudioAnnotationMapper.class);
    private final BookChapterMapper bookChapters = mock(BookChapterMapper.class);
    private final ChapterStudioService service = new ChapterStudioService(runs, plans, workingCopies, decisions,
            continuity, drafts, inputs, critic, adoption, settlements, annotationStore, bookChapters);

    @Test
    void studioReturnsCandidateAndReviewWithoutWorkingCopy() {
        String content = "第一段平静。\n第二段有问题。";
        ReviewReport report = report(7, true,
                Map.of("PLOT_ADVANCE", 4, "CHARACTER", 3, "CONFLICT", 4, "PACING", 3, "PROSE", 5, "ENDING_HOOK", 4),
                List.of(issue("HIGH", "TIMELINE", "有问题", "第二段有问题。", "删掉问题段")));
        stubChapter("READY", true, content, report);

        ChapterStudioVo vo = service.studio(BOOK_ID, RUN_ID, KEY);

        assertEquals(4, vo.chapter().ordinal());
        assertEquals("第一段平静。\n第二段有问题。", vo.workingCopy().content());
        assertEquals(0L, vo.workingCopy().revision());
        assertFalse(vo.workingCopy().dirty());
        assertEquals("READY", vo.review().status());
        assertFalse(vo.review().stale());
        assertEquals(7, vo.review().overallScore());
        assertEquals(6, vo.review().dimensions().size());
        assertEquals("情节推进", vo.review().dimensions().get(0).label());
        assertEquals(5.0, vo.review().dimensions().get(0).max());

        assertEquals(1, vo.issues().size());
        var issue = vo.issues().get(0);
        assertEquals("critic:0", issue.id());
        assertEquals("CRITIC", issue.source());
        assertEquals("HIGH", issue.severity());
        assertNotNull(issue.anchor());
        assertTrue(issue.anchor().verified());
        assertEquals(1, issue.anchor().paragraph());
        assertEquals(0, issue.anchor().start());
        assertEquals(7, issue.anchor().end());

        assertFalse(vo.capabilities().canAdopt());
        assertEquals("RESOLVE_HIGH", vo.capabilities().primaryAction());
        assertTrue(vo.capabilities().blockedReasons().stream().anyMatch(b -> "HIGH_ISSUES".equals(b.code())));
    }

    @Test
    void studioPrefersWorkingCopyAndMarksReviewStale() {
        String candidateText = "原始候选正文。";
        ReviewReport report = report(8, true, Map.of("PROSE", 4), List.of());
        stubChapter("READY", true, candidateText, report);
        BookChapterWorkingCopy copy = copy(3L, 2L, "作者改后的正文。");
        when(workingCopies.find(RUN_ID, KEY)).thenReturn(copy);

        ChapterStudioVo vo = service.studio(BOOK_ID, RUN_ID, KEY);

        assertEquals(3L, vo.workingCopy().revision());
        assertEquals("作者改后的正文。", vo.workingCopy().content());
        assertEquals(2L, vo.review().reviewedRevision());
        assertTrue(vo.review().stale());
        assertEquals("STALE", vo.review().status());
        assertTrue(vo.workingCopy().dirty());
        assertEquals("REVIEW_STALE", vo.capabilities().primaryAction());
        assertFalse(vo.capabilities().canAdopt());
        assertTrue(vo.capabilities().blockedReasons().stream().anyMatch(b -> "REVIEW_STALE".equals(b.code())));
    }

    @Test
    void studioMergesContinuityConflictAndSortsHighFirst() {
        String content = "第一段平静。\n第二段有问题。";
        ReviewReport report = report(6, false, Map.of("PROSE", 3),
                List.of(issue("LOW", "STYLE_DRIFT", "措辞偏现代", "第一段", "调整措辞")));
        stubChapter("READY", true, content, report);
        String continuityJson = JsonUtil.toJson(new BookContinuity.Report("第三日", "摘要", List.of(),
                List.of(new BookContinuity.Finding("c1", BookContinuity.Kind.LOCKED, "地点锁定", 
                                BookContinuity.Verdict.CONFLICT, "与设定冲突",
                                new BookContinuity.Evidence(1, 0, 7, "第二段有问题。"), false, null),
                        new BookContinuity.Finding("c2", BookContinuity.Kind.REVEAL, "已通过",
                                BookContinuity.Verdict.PASS, "通过", null, false, null),
                        new BookContinuity.Finding("c3", BookContinuity.Kind.LOCKED, "已裁定",
                                BookContinuity.Verdict.CONFLICT, "作者裁定误报", null, true, "误报")),
                List.of()));
        when(continuity.current(RUN_ID, KEY.toString())).thenReturn(
                new com.linpj.novel.create.mapper.novel.BookContinuityMapper.Current(
                        1L, RUN_ID, BOOK_ID, PLAN_ID, KEY.toString(), 1, 5L, "fp", content,
                        null, "COMPLETED", null, null, null, continuityJson, null));

        ChapterStudioVo vo = service.studio(BOOK_ID, RUN_ID, KEY);

        assertEquals(2, vo.issues().size());
        assertEquals("continuity:c1", vo.issues().get(0).id());
        assertEquals("CONTINUITY", vo.issues().get(0).source());
        assertEquals("HIGH", vo.issues().get(0).severity());
        assertTrue(vo.issues().get(0).anchor().verified());
        assertEquals("critic:0", vo.issues().get(1).id());
        assertEquals("LOW", vo.issues().get(1).severity());
        assertEquals("RESOLVE_HIGH", vo.capabilities().primaryAction());
        assertEquals(2, vo.review().issueCount());
        assertEquals(1, vo.review().highCount());
    }

    @Test
    void studioBuildsDecisionCardForUnresolvedContinuityConflict() {
        String content = "第一段平静。\n春三月的水，不冷。";
        ReviewReport report = report(7, true, Map.of("PROSE", 4), List.of());
        stubChapter("READY", true, content, report);
        stubContinuity(content, new BookContinuity.Finding("c1", BookContinuity.Kind.LOCKED, "十月刚过，江面结薄冰",
                BookContinuity.Verdict.CONFLICT, "季节倒退，与第 2 章冲突",
                new BookContinuity.Evidence(2, 0, 8, "春三月的水，不冷。"), false, null));

        ChapterStudioVo vo = service.studio(BOOK_ID, RUN_ID, KEY);

        assertNotNull(vo.decision());
        assertEquals("continuity:c1", vo.decision().issueId());
        assertEquals("c1", vo.decision().checkId());
        assertFalse(vo.decision().resolved());
        assertEquals("待你裁定 · 连续性", vo.decision().kicker());
        assertTrue(vo.decision().title().contains("十月刚过，江面结薄冰"));
        assertEquals("春三月的水，不冷。", vo.decision().evidence());
        assertEquals(3, vo.decision().options().size());
        assertEquals(List.of("A", "B", "C"),
                vo.decision().options().stream().map(ChapterStudioVo.DecisionOption::plan).toList());
        assertFalse(vo.issues().get(0).resolved());
    }

    @Test
    void decidePlanARemovesConflictSentenceAndAdjudicatesContinuity() {
        String content = "第一段平静。\n春三月的水，不冷。";
        ReviewReport report = report(7, true, Map.of("PROSE", 4), List.of());
        stubChapter("READY", true, content, report);
        stubContinuity(content, new BookContinuity.Finding("c1", BookContinuity.Kind.LOCKED, "十月刚过，江面结薄冰",
                BookContinuity.Verdict.CONFLICT, "季节倒退，与第 2 章冲突",
                new BookContinuity.Evidence(2, 0, 8, "春三月的水，不冷。"), false, null));
        java.util.concurrent.atomic.AtomicReference<BookChapterWorkingCopy> saved =
                new java.util.concurrent.atomic.AtomicReference<>();
        when(workingCopies.find(RUN_ID, KEY)).thenAnswer(invocation -> saved.get());
        when(workingCopies.insert(any(BookChapterWorkingCopy.class))).thenAnswer(invocation -> {
            saved.set(invocation.getArgument(0));
            return 1;
        });
        when(workingCopies.markReviewed(eq(RUN_ID), eq(KEY), anyLong())).thenAnswer(invocation -> {
            BookChapterWorkingCopy row = saved.get();
            if (row == null || !row.getWorkingRevision().equals(invocation.getArgument(2))) {
                return 0;
            }
            row.setReviewedRevision(row.getWorkingRevision());
            row.setReviewStatus("FRESH");
            return 1;
        });
        List<BookChapterStudioDecision> store = new java.util.ArrayList<>();
        when(decisions.selectList(any())).thenAnswer(invocation -> new java.util.ArrayList<>(store));
        when(decisions.insert(any(BookChapterStudioDecision.class))).thenAnswer(invocation -> {
            store.add(invocation.getArgument(0));
            return 1;
        });

        ChapterStudioVo vo = service.decide(BOOK_ID, RUN_ID, KEY,
                new ChapterDecisionRequest(0L, "continuity:c1", "A"), 99L);

        ArgumentCaptor<BookChapterWorkingCopy> savedCopy = ArgumentCaptor.forClass(BookChapterWorkingCopy.class);
        verify(workingCopies).insert(savedCopy.capture());
        assertEquals("第一段平静。", savedCopy.getValue().getContent());
        ArgumentCaptor<BookChapterStudioDecision> savedDecision =
                ArgumentCaptor.forClass(BookChapterStudioDecision.class);
        verify(decisions).insert(savedDecision.capture());
        assertEquals("A", savedDecision.getValue().getPlan());
        assertTrue(savedDecision.getValue().getContentApplied());
        ArgumentCaptor<BookCreationIssueResolveRequest> resolve =
                ArgumentCaptor.forClass(BookCreationIssueResolveRequest.class);
        verify(continuity).adjudicate(eq(BOOK_ID), eq(RUN_ID), eq(KEY), eq("c1"), resolve.capture());
        assertEquals(3L, resolve.getValue().expectedVersion());
        assertEquals(11L, resolve.getValue().candidateId());
        assertEquals(2, resolve.getValue().candidateRevision());

        assertTrue(vo.decision().resolved());
        assertEquals("A", vo.decision().resolvedPlan());
        assertEquals("已裁定 · 连续性", vo.decision().kicker());
        assertEquals(0, vo.review().highCount());
        assertEquals(0, vo.review().issueCount());
        assertTrue(vo.issues().stream().allMatch(ChapterStudioVo.Issue::resolved));
        assertEquals("READY", vo.review().status());
        assertFalse(vo.review().stale());
        assertTrue(vo.capabilities().canAdopt());
        assertEquals("ADOPT", vo.capabilities().primaryAction());
    }

    @Test
    void decidePlanCKeepsContentAndAdjudicates() {
        String content = "第一段平静。\n春三月的水，不冷。";
        ReviewReport report = report(7, true, Map.of("PROSE", 4), List.of());
        stubChapter("READY", true, content, report);
        stubContinuity(content, new BookContinuity.Finding("c1", BookContinuity.Kind.LOCKED, "十月刚过，江面结薄冰",
                BookContinuity.Verdict.CONFLICT, "季节倒退",
                new BookContinuity.Evidence(2, 0, 8, "春三月的水，不冷。"), false, null));
        when(workingCopies.find(RUN_ID, KEY)).thenReturn(null);
        List<BookChapterStudioDecision> store = new java.util.ArrayList<>();
        when(decisions.selectList(any())).thenAnswer(invocation -> new java.util.ArrayList<>(store));
        when(decisions.insert(any(BookChapterStudioDecision.class))).thenAnswer(invocation -> {
            store.add(invocation.getArgument(0));
            return 1;
        });

        ChapterStudioVo vo = service.decide(BOOK_ID, RUN_ID, KEY,
                new ChapterDecisionRequest(0L, "continuity:c1", "C"), 99L);

        verify(workingCopies, never()).insert(any(BookChapterWorkingCopy.class));
        verify(workingCopies, never()).updateContent(anyLong(), any(), anyLong(), any(), anyInt(), any());
        verify(continuity).adjudicate(eq(BOOK_ID), eq(RUN_ID), eq(KEY), eq("c1"), any());
        assertTrue(vo.decision().resolved());
        assertEquals("C", vo.decision().resolvedPlan());
        assertEquals("READY", vo.review().status());
        assertEquals(0, vo.review().highCount());
    }

    @Test
    void decideRejectsStaleRevisionInvalidPlanAndDuplicateDecision() {
        String content = "第一段平静。\n春三月的水，不冷。";
        ReviewReport report = report(7, true, Map.of("PROSE", 4), List.of());
        stubChapter("READY", true, content, report);
        stubContinuity(content, new BookContinuity.Finding("c1", BookContinuity.Kind.LOCKED, "十月刚过，江面结薄冰",
                BookContinuity.Verdict.CONFLICT, "季节倒退",
                new BookContinuity.Evidence(2, 0, 8, "春三月的水，不冷。"), false, null));
        when(workingCopies.find(RUN_ID, KEY)).thenReturn(copy(2L, 2L, content));

        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> service.decide(BOOK_ID, RUN_ID, KEY,
                        new ChapterDecisionRequest(2L, "continuity:c1", "Z"), 99L)).getCode());
        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> service.decide(BOOK_ID, RUN_ID, KEY,
                        new ChapterDecisionRequest(1L, "continuity:c1", "C"), 99L)).getCode());

        BookChapterStudioDecision existing = new BookChapterStudioDecision();
        existing.setId(5L);
        existing.setRunId(RUN_ID);
        existing.setChapterKey(KEY);
        existing.setIssueId("continuity:c1");
        existing.setPlan("C");
        when(decisions.selectList(any())).thenReturn(List.of(existing));
        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> service.decide(BOOK_ID, RUN_ID, KEY,
                        new ChapterDecisionRequest(2L, "continuity:c1", "C"), 99L)).getCode());
    }

    @Test
    void reReviewRunsCriticOnWorkingCopyAndStoresFreshReport() {
        String content = "作者改后的正文。";
        ReviewReport oldReport = report(6, false, Map.of("PROSE", 3), List.of());
        stubChapter("READY", true, "原始候选正文。", oldReport);
        BookChapterWorkingCopy copy = copy(2L, 1L, content);
        copy.setReviewReport(JsonUtil.toJson(oldReport));
        when(workingCopies.find(RUN_ID, KEY)).thenAnswer(invocation -> copy);
        when(workingCopies.markReviewRunning(RUN_ID, KEY, 2L)).thenReturn(1);
        ReviewReport fresh = report(9, true,
                Map.of("PLOT_ADVANCE", 5, "CHARACTER", 4, "CONFLICT", 4, "PACING", 4, "PROSE", 5, "ENDING_HOOK", 4),
                List.of());
        when(inputs.load(5L, "fp", RUN_ID, KEY, BOOK_ID, PLAN_ID)).thenReturn(snapshot());
        when(critic.review(any(CriticContext.class))).thenReturn(new CriticAgent.ReviewResult(fresh, 120));
        when(workingCopies.saveReview(eq(RUN_ID), eq(KEY), eq(2L), any(), eq(99L))).thenAnswer(invocation -> {
            copy.setReviewReport(invocation.getArgument(3));
            copy.setReviewedRevision(2L);
            copy.setReviewStatus("FRESH");
            copy.setReviewedAt(new Date());
            return 1;
        });

        ChapterStudioVo vo = service.reReview(BOOK_ID, RUN_ID, KEY, new ChapterReReviewRequest(2L), 99L);

        verify(workingCopies).markReviewRunning(RUN_ID, KEY, 2L);
        ArgumentCaptor<String> reportJson = ArgumentCaptor.forClass(String.class);
        verify(workingCopies).saveReview(eq(RUN_ID), eq(KEY), eq(2L), reportJson.capture(), eq(99L));
        assertEquals(9, JsonUtil.fromJson(reportJson.getValue(), ReviewReport.class).getOverallScore());
        assertEquals(9, vo.review().overallScore());
        assertEquals("READY", vo.review().status());
        assertFalse(vo.review().stale());
        assertTrue(vo.capabilities().canAdopt());
    }

    @Test
    void reReviewRejectsStaleRevisionWithoutCallingCritic() {
        stubChapter("READY", true, "原始候选正文。", report(7, true, Map.of("PROSE", 4), List.of()));
        when(workingCopies.find(RUN_ID, KEY)).thenReturn(copy(2L, 1L, "作者改后的正文。"));

        BusinessException error = assertThrows(BusinessException.class, () -> service.reReview(
                BOOK_ID, RUN_ID, KEY, new ChapterReReviewRequest(1L), 99L));

        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), error.getCode());
        verify(critic, never()).review(any(CriticContext.class));
        verify(workingCopies, never()).markReviewRunning(anyLong(), any(), anyLong());
    }

    @Test
    void reReviewMarksStaleWhenCriticFails() {
        stubChapter("READY", true, "原始候选正文。", report(7, true, Map.of("PROSE", 4), List.of()));
        BookChapterWorkingCopy copy = copy(2L, 1L, "作者改后的正文。");
        when(workingCopies.find(RUN_ID, KEY)).thenReturn(copy);
        when(workingCopies.markReviewRunning(RUN_ID, KEY, 2L)).thenReturn(1);
        when(inputs.load(5L, "fp", RUN_ID, KEY, BOOK_ID, PLAN_ID)).thenReturn(snapshot());
        when(critic.review(any(CriticContext.class))).thenThrow(new IllegalStateException("模型不可用"));

        BusinessException error = assertThrows(BusinessException.class, () -> service.reReview(
                BOOK_ID, RUN_ID, KEY, new ChapterReReviewRequest(2L), 99L));

        assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), error.getCode());
        verify(workingCopies).failReview(RUN_ID, KEY, 2L);
        verify(workingCopies, never()).saveReview(anyLong(), any(), anyLong(), any(), any());
    }

    @Test
    void adoptDelegatesToBookAdoptionWithWorkingCopyRevision() {
        stubChapter("READY", true, "原始候选正文。", report(7, true, Map.of("PROSE", 4), List.of()));
        when(inputs.load(5L, "fp", RUN_ID, KEY, BOOK_ID, PLAN_ID)).thenReturn(snapshot());
        when(workingCopies.find(RUN_ID, KEY)).thenReturn(copy(2L, 2L, "作者改后的正文。"));

        service.adopt(BOOK_ID, RUN_ID, KEY, new ChapterAdoptRequest(3L));

        ArgumentCaptor<BookAdoptionRequest> captured = ArgumentCaptor.forClass(BookAdoptionRequest.class);
        verify(adoption).adopt(eq(BOOK_ID), eq(RUN_ID), captured.capture());
        assertEquals(3L, captured.getValue().expectedVersion());
        var selection = captured.getValue().chapters().get(0);
        assertEquals(KEY, selection.chapterKey());
        assertEquals(11L, selection.candidateId());
        assertEquals(2, selection.candidateRevision());
        assertEquals(2L, selection.workingRevision());
    }

    @Test
    void adoptWithoutWorkingCopyLeavesWorkingRevisionNull() {
        stubChapter("READY", true, "原始候选正文。", report(7, true, Map.of("PROSE", 4), List.of()));
        when(inputs.load(5L, "fp", RUN_ID, KEY, BOOK_ID, PLAN_ID)).thenReturn(snapshot());
        when(workingCopies.find(RUN_ID, KEY)).thenReturn(null);

        service.adopt(BOOK_ID, RUN_ID, KEY, new ChapterAdoptRequest(3L));

        ArgumentCaptor<BookAdoptionRequest> captured = ArgumentCaptor.forClass(BookAdoptionRequest.class);
        verify(adoption).adopt(eq(BOOK_ID), eq(RUN_ID), captured.capture());
        assertNull(captured.getValue().chapters().get(0).workingRevision());
    }

    @Test
    void adoptedChapterShowsFinalDraftAndPublishAction() {
        stubAdoptedChapter();
        when(settlements.latestForChapter(51L, 3L)).thenReturn(new BookSettlementMapper.Settlement(
                61L, BOOK_ID, 51L, 3L, 4, "雨夜来客", "DONE", null, "DONE", 0, null,
                "DONE", 0, null, "{}", "{}"));

        ChapterStudioVo vo = service.studio(BOOK_ID, RUN_ID, KEY);

        assertEquals("定稿后的正文。", vo.workingCopy().content());
        assertEquals(51L, vo.versions().finalDraftId());
        assertEquals(3L, vo.versions().finalRevision());
        assertFalse(vo.capabilities().canEdit());
        assertFalse(vo.capabilities().canAdopt());
        assertTrue(vo.capabilities().canPublish());
        assertEquals("PUBLISH", vo.capabilities().primaryAction());
        assertTrue(vo.capabilities().blockedReasons().isEmpty());
        assertEquals("SYNCED", vo.canon().status());
        assertEquals("已写入正典 · 章节摘要与知识库已同步", vo.canon().message());
        assertEquals("候选正文。", vo.comparison().candidateText());
        assertEquals("定稿后的正文。", vo.comparison().finalText());
        assertTrue(vo.comparison().hasFinal());
        assertTrue(vo.capabilities().canPublish());
        assertFalse(vo.published().published());
    }

    @Test
    void publishedChapterDisablesPublishAction() {
        stubAdoptedChapter();
        BookChapter row = new BookChapter();
        row.setId(77L);
        row.setBookId(BOOK_ID);
        row.setChapterNum(4);
        row.setSourceDraftId(51L);
        row.setSourceContentRevision(3L);
        when(bookChapters.selectOne(any())).thenReturn(row);

        ChapterStudioVo vo = service.studio(BOOK_ID, RUN_ID, KEY);

        assertTrue(vo.published().published());
        assertEquals(77L, vo.published().chapterId());
        assertEquals(3, vo.published().contentRevision());
        assertFalse(vo.capabilities().canPublish());
        assertEquals("PUBLISHED", vo.capabilities().primaryAction());
    }

    @Test
    void canonStatusReportsSyncingWhileProjectionPending() {
        stubAdoptedChapter();
        when(settlements.latestForChapter(51L, 3L)).thenReturn(new BookSettlementMapper.Settlement(
                61L, BOOK_ID, 51L, 3L, 4, "雨夜来客", "DONE", null, "PENDING", 0, null,
                "DONE", 0, null, "{}", "{}"));

        ChapterStudioVo vo = service.studio(BOOK_ID, RUN_ID, KEY);

        assertEquals("SYNCING", vo.canon().status());
        assertTrue(vo.canon().message().contains("同步中"));
    }

    private void stubAdoptedChapter() {
        when(runs.find(BOOK_ID, RUN_ID)).thenReturn(run());
        when(runs.chapters(RUN_ID)).thenReturn(List.of(new BookCreationRunMapper.Chapter(
                KEY.toString(), 4, "ADOPTED", 1, 71L, "COMPLETED", null, null, 11L, 5L, "候选正文。", true, 2000)));
        when(runs.candidate(RUN_ID, KEY.toString())).thenReturn(null);
        CreateBook draft = new CreateBook();
        draft.setId(51L);
        draft.setBookId(BOOK_ID);
        draft.setNumber(4);
        draft.setContentRevision(3L);
        draft.setContent("定稿后的正文。");
        when(drafts.selectOne(any())).thenReturn(draft);
    }

    @Test
    void studioAnchorMarksUnmatchedQuoteUnverified() {
        var anchor = ChapterStudioService.anchor("第一段。\n第二段。", "不存在的引文");
        assertNotNull(anchor);
        assertFalse(anchor.verified());
        assertNull(ChapterStudioService.anchor("正文", "  "));
    }

    @Test
    void saveWorkingCopyCreatesFirstRevision() {
        stubChapter("READY", true, "原始正文", report(7, true, Map.of("PROSE", 4), List.of()));
        when(workingCopies.find(RUN_ID, KEY)).thenReturn(null);
        when(workingCopies.insert(any(BookChapterWorkingCopy.class))).thenReturn(1);

        var saved = service.saveWorkingCopy(BOOK_ID, RUN_ID, KEY,
                new ChapterWorkingCopyRequest(0L, "作者新写的正文。"), 99L);

        assertEquals(1L, saved.revision());
        assertEquals("作者新写的正文。", saved.content());
        assertEquals(7, saved.wordCount());
        assertEquals(11L, saved.baseCandidateId());
        assertTrue(saved.dirty());
        verify(workingCopies).insert(any(BookChapterWorkingCopy.class));
        verify(workingCopies, never()).updateContent(anyLong(), any(), anyLong(), any(), anyInt(), any());
    }

    @Test
    void saveWorkingCopyUpdatesWithMatchingRevision() {
        stubChapter("READY", true, "原始正文", report(7, true, Map.of("PROSE", 4), List.of()));
        when(workingCopies.find(RUN_ID, KEY)).thenReturn(copy(2L, 2L, "旧正文"));
        when(workingCopies.updateContent(RUN_ID, KEY, 2L, "新正文", 3, 99L)).thenReturn(1);

        var saved = service.saveWorkingCopy(BOOK_ID, RUN_ID, KEY,
                new ChapterWorkingCopyRequest(2L, "新正文"), 99L);

        assertEquals(3L, saved.revision());
        assertEquals("新正文", saved.content());
        assertEquals(3, saved.wordCount());
        assertNotNull(saved.updatedAt());
        verify(workingCopies).updateContent(RUN_ID, KEY, 2L, "新正文", 3, 99L);
    }

    @Test
    void saveWorkingCopyRejectsStaleRevision() {
        stubChapter("READY", true, "原始正文", report(7, true, Map.of("PROSE", 4), List.of()));
        when(workingCopies.find(RUN_ID, KEY)).thenReturn(copy(2L, 2L, "旧正文"));

        BusinessException error = assertThrows(BusinessException.class, () -> service.saveWorkingCopy(
                BOOK_ID, RUN_ID, KEY, new ChapterWorkingCopyRequest(1L, "新正文"), 99L));

        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), error.getCode());
        verify(workingCopies, never()).updateContent(anyLong(), any(), anyLong(), any(), anyInt(), any());
    }

    @Test
    void saveWorkingCopyRejectsConflictWhenUpdateAffectsNoRow() {
        stubChapter("READY", true, "原始正文", report(7, true, Map.of("PROSE", 4), List.of()));
        when(workingCopies.find(RUN_ID, KEY)).thenReturn(copy(2L, 2L, "旧正文"));
        when(workingCopies.updateContent(eq(RUN_ID), eq(KEY), eq(2L), any(), anyInt(), any())).thenReturn(0);

        BusinessException error = assertThrows(BusinessException.class, () -> service.saveWorkingCopy(
                BOOK_ID, RUN_ID, KEY, new ChapterWorkingCopyRequest(2L, "新正文"), 99L));

        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), error.getCode());
    }

    @Test
    void saveWorkingCopyRejectsInvalidRequests() {
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> service.saveWorkingCopy(BOOK_ID, RUN_ID, KEY, null, 99L)).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> service.saveWorkingCopy(BOOK_ID, RUN_ID, KEY,
                        new ChapterWorkingCopyRequest(0L, null), 99L)).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> service.saveWorkingCopy(BOOK_ID, RUN_ID, KEY,
                        new ChapterWorkingCopyRequest(null, "正文"), 99L)).getCode());
        String tooLong = "字".repeat(200_001);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> service.saveWorkingCopy(BOOK_ID, RUN_ID, KEY,
                        new ChapterWorkingCopyRequest(0L, tooLong), 99L)).getCode());
    }

    /* ---------------- fixtures ---------------- */

    private void stubChapter(String status, boolean continuityReady, String content, ReviewReport report) {
        when(runs.find(BOOK_ID, RUN_ID)).thenReturn(run());
        when(runs.chapters(RUN_ID)).thenReturn(List.of(new BookCreationRunMapper.Chapter(
                KEY.toString(), 4, status, 1, 71L, "COMPLETED", null, null, 11L, 5L, content, continuityReady, 2000)));
        when(runs.candidate(RUN_ID, KEY.toString())).thenReturn(
                new BookCreationRunMapper.Candidate(11L, 2, content, JsonUtil.toJson(report), 5L, "fp"));
    }

    private void stubContinuity(String content, BookContinuity.Finding... findings) {
        String continuityJson = JsonUtil.toJson(new BookContinuity.Report("第三日", "摘要", List.of(),
                List.of(findings), List.of()));
        when(continuity.current(RUN_ID, KEY.toString())).thenReturn(
                new com.linpj.novel.create.mapper.novel.BookContinuityMapper.Current(
                        1L, RUN_ID, BOOK_ID, PLAN_ID, KEY.toString(), 1, 5L, "fp", content,
                        null, "COMPLETED", null, null, null, continuityJson, null));
    }

    @Test
    void annotateStoresParagraphQuoteAndNote() {
        stubChapter("READY", true, "第一段。\n春三月的水，不冷。", report(7, true, Map.of("PROSE", 4), List.of()));
        when(annotationStore.insert(any(BookChapterStudioAnnotation.class))).thenReturn(1);

        ChapterStudioVo vo = service.annotate(BOOK_ID, RUN_ID, KEY,
                new ChapterAnnotationRequest(1, "春三月的水", "季节要统一"), 99L);

        ArgumentCaptor<BookChapterStudioAnnotation> saved =
                ArgumentCaptor.forClass(BookChapterStudioAnnotation.class);
        verify(annotationStore).insert(saved.capture());
        assertEquals(1, saved.getValue().getParagraph());
        assertEquals("春三月的水", saved.getValue().getQuote());
        assertEquals("季节要统一", saved.getValue().getNote());
        assertEquals(99L, saved.getValue().getCreatedBy());
        assertTrue(vo.annotations().isEmpty());
    }

    @Test
    void studioListsAnnotationsOrderedByParagraph() {
        stubChapter("READY", true, "第一段。\n第二段。", report(7, true, Map.of("PROSE", 4), List.of()));
        when(annotationStore.selectList(any())).thenReturn(List.of(
                annotation(5L, 1, "第二段", "这里节奏太慢"),
                annotation(3L, 0, "第一段", "开场可以更冷")));

        ChapterStudioVo vo = service.studio(BOOK_ID, RUN_ID, KEY);

        assertEquals(2, vo.annotations().size());
        assertEquals(1, vo.annotations().get(0).paragraph());
        assertEquals("这里节奏太慢", vo.annotations().get(0).note());
        assertNotNull(vo.annotations().get(0).createdAt());
    }

    @Test
    void annotateRejectsBlankNoteAndDeleteRejectsMissingRow() {
        stubChapter("READY", true, "正文。", report(7, true, Map.of("PROSE", 4), List.of()));

        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> service.annotate(BOOK_ID, RUN_ID, KEY, new ChapterAnnotationRequest(0, "正文", "  "), 99L))
                .getCode());
        verify(annotationStore, never()).insert(any(BookChapterStudioAnnotation.class));

        when(annotationStore.delete(any())).thenReturn(0);
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), assertThrows(BusinessException.class,
                () -> service.deleteAnnotation(BOOK_ID, RUN_ID, KEY, 5L)).getCode());
    }

    @Test
    void referencesComeFromFrozenSnapshotEvidence() {
        stubChapter("READY", true, "正文。", report(7, true, Map.of("PROSE", 4), List.of()));
        when(inputs.load(5L, "fp", RUN_ID, KEY, BOOK_ID, PLAN_ID)).thenReturn(snapshot(List.of(
                new BookCreationSnapshot.Evidence("WIKI", 5L, 2, 12L, 34L, null, "3", "正典片段"),
                new BookCreationSnapshot.Evidence("REFERENCE", 9L, 1, null, null, null, "1/2/abc", "素材片段"))));

        var references = service.references(BOOK_ID, RUN_ID, KEY);

        assertEquals(2, references.size());
        assertEquals("WIKI", references.get(0).kind());
        assertEquals(12L, references.get(0).pageId());
        assertEquals("3", references.get(0).sourceVersion());
        assertEquals("正典片段", references.get(0).text());
        assertEquals("REFERENCE", references.get(1).kind());
    }

    private static BookChapterStudioAnnotation annotation(long id, int paragraph, String quote, String note) {
        BookChapterStudioAnnotation row = new BookChapterStudioAnnotation();
        row.setId(id);
        row.setRunId(RUN_ID);
        row.setChapterKey(KEY);
        row.setParagraph(paragraph);
        row.setQuote(quote);
        row.setNote(note);
        row.setCreatedAt(new Date());
        return row;
    }

    private static BookCreationSnapshot snapshot() {
        return snapshot(List.of());
    }

    private static BookCreationSnapshot snapshot(List<BookCreationSnapshot.Evidence> evidence) {
        var card = new BookPlanContent.ChapterCard(KEY, "雨夜来客", "推进主线", "发现铜铃", 2000, "第三日");
        var facts = new FrozenRuleFacts(List.of(), List.of(), Map.of(), Map.of(), Map.of(), List.of(),
                List.of(), List.of(), List.of(), Map.of(), Set.of(), Set.of(), Map.of());
        return new BookCreationSnapshot(1, RUN_ID, BOOK_ID, PLAN_ID, 2L, KEY, 4, 1, card,
                null, null, "第三人称", "冷峻克制", List.of(), "世界设定", List.of(), List.of(), List.of(),
                facts, evidence, false);
    }

    private static BookCreationRunMapper.Run run() {        return new BookCreationRunMapper.Run(RUN_ID, BOOK_ID, PLAN_ID, 2L, null, "WORKFLOW", "STANDARD", 1, 12,
                "{}", "{}", "READY", 3L, true, false, null, null, "fingerprint");
    }

    private static ReviewReport report(int overall, boolean approved, Map<String, Integer> scores, List<Issue> issues) {
        ReviewReport report = new ReviewReport();
        report.setOverallScore(overall);
        report.setApproved(approved);
        report.setSummary("总体可用");
        report.setDimensionScores(new java.util.LinkedHashMap<>(scores));
        report.setIssues(new java.util.ArrayList<>(issues));
        return report;
    }

    private static Issue issue(String severity, String type, String problem, String evidence, String suggestion) {
        Issue issue = new Issue();
        issue.setSeverity(severity);
        issue.setType(type);
        issue.setProblem(problem);
        issue.setEvidence(evidence);
        issue.setSuggestion(suggestion);
        return issue;
    }

    private static BookChapterWorkingCopy copy(long revision, long reviewedRevision, String content) {
        BookChapterWorkingCopy copy = new BookChapterWorkingCopy();
        copy.setId(1L);
        copy.setRunId(RUN_ID);
        copy.setChapterKey(KEY);
        copy.setBaseCandidateId(11L);
        copy.setWorkingRevision(revision);
        copy.setReviewedRevision(reviewedRevision);
        copy.setContent(content);
        copy.setWordCount(content.length());
        copy.setReviewStatus("STALE");
        copy.setUpdatedAt(new Date());
        return copy;
    }
}
