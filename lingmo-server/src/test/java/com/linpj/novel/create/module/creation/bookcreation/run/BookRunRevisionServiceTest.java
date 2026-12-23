package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookRunRevisionMapper;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookCandidateReuse;

class BookRunRevisionServiceTest {
    private static final String KEY = "22dbbe64-7b97-40eb-8488-9e4db9ee451e";
    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookRunRevisionMapper revisions = mock(BookRunRevisionMapper.class);
    private final BookRunWakeup wakeup = mock(BookRunWakeup.class);
    private final BookCreationExecution executions = mock(BookCreationExecution.class);
    private final BookCreationContextService inputs = mock(BookCreationContextService.class);
    private final com.linpj.novel.create.module.creation.mapper.BookDependencyMapper dependencies =
            mock(com.linpj.novel.create.module.creation.mapper.BookDependencyMapper.class);
    private final WikiPageService wikiPages = mock(WikiPageService.class);
    private final BookRunRevisionService service = new BookRunRevisionService(runs, revisions, mock(CreateBookMapper.class),
            executions, wakeup, mock(BookCandidateReuse.class), inputs,
            new com.linpj.novel.create.module.creation.security.InputGuard(), dependencies, wikiPages);

    @Test
    void authorMustConfirmInvalidatingLaterCandidatesBeforeTheRewriteIsQueued() {
        var run = BookRunAdvancerTest.run("READY", true, null);
        when(runs.chapters(31L)).thenReturn(List.of(
                new BookCreationRunMapper.Chapter(KEY, 5, "READY", 1, 70L, "COMPLETED", null, 19L, 17L, "旧稿", true, 1600),
                new BookCreationRunMapper.Chapter("later", 6, "READY", 1, 71L, "COMPLETED", null, 20L, 18L, "后章", true, 1600)));
        assertThrows(BusinessException.class, () -> service.rewrite(run, KEY, 19L, "调整视角", false));
        assertThrows(BusinessException.class, () -> service.rewrite(run, KEY, 18L, "调整视角", true));
        verify(revisions, never()).invalidateRewrite(anyLong(), anyInt(), anyLong(), anyString());
        when(revisions.invalidateRewrite(31L, 5, 19L, "调整视角")).thenReturn(2);
        when(runs.transition(31L, 4L, "QUEUED", null, null)).thenReturn(1);

        service.rewrite(run, KEY, 19L, "调整视角", true);

        var ordered = inOrder(revisions, runs, wakeup);
        ordered.verify(revisions).cancelSuffix(31L, 5);
        ordered.verify(revisions).invalidateRewrite(31L, 5, 19L, "调整视角");
        ordered.verify(runs).transition(31L, 4L, "QUEUED", null, null);
        ordered.verify(wakeup).afterTransition(31L, 5L);
    }

    @Test
    void rewriteImpactPropagatesAlongDependenciesAndFallsBackWithoutEvidence() {
        var run = BookRunAdvancerTest.run("READY", true, null);
        String second = "9017eb32-dfd4-45c3-943e-7340afe46839";
        when(runs.chapters(31L)).thenReturn(List.of(
                new BookCreationRunMapper.Chapter(KEY, 5, "READY", 1, 70L, "COMPLETED", null, 19L, 17L, "旧稿", true, 1600),
                new BookCreationRunMapper.Chapter(second, 6, "READY", 1, 71L, "COMPLETED", null, 20L, 18L, "后章", true, 1600)));
        when(dependencies.byRun(31L)).thenReturn(List.of(
                new com.linpj.novel.create.module.creation.mapper.BookDependencyMapper.Dependency(1, 31, "CHAPTER", 6,
                        "CHAPTER", "chapter:5", 5, null)));

        var impact = service.impact(run, KEY);

        assertEquals(List.of(6), impact.laterCandidates());
        assertFalse(impact.conservative());
        assertEquals(1, impact.evidence().size());

        when(dependencies.byRun(31L)).thenReturn(List.of());
        var fallback = service.impact(run, KEY);

        assertEquals(List.of(6), fallback.laterCandidates());
        assertTrue(fallback.conservative());
        assertEquals("无依赖记录：保守失效", fallback.evidence().get(0).reason());
    }

    @Test
    void evidenceDrawnFromARewrittenChapterPropagatesTheImpact() {
        var run = BookRunAdvancerTest.run("READY", true, null);
        String second = "9017eb32-dfd4-45c3-943e-7340afe46839";
        when(runs.chapters(31L)).thenReturn(List.of(
                new BookCreationRunMapper.Chapter(KEY, 5, "READY", 1, 70L, "COMPLETED", null, 19L, 17L, "旧稿", true, 1600),
                new BookCreationRunMapper.Chapter(second, 6, "READY", 1, 71L, "COMPLETED", null, 20L, 18L, "后章", true, 1600)));
        // 第 6 章引用了来自第 5 章的 EVIDENCE：改写第 5 章同样会影响第 6 章
        when(dependencies.byRun(31L)).thenReturn(List.of(
                new com.linpj.novel.create.module.creation.mapper.BookDependencyMapper.Dependency(1, 31, "CHAPTER", 6,
                        "EVIDENCE", "CHAPTER:100", 5, null)));

        var impact = service.impact(run, KEY);

        assertEquals(List.of(6), impact.laterCandidates());
        assertFalse(impact.conservative());
    }

    @Test
    void wikiPageVersionChangePropagatesToDependentCandidates() {
        var run = BookRunAdvancerTest.run("READY", true, null);
        String second = "9017eb32-dfd4-45c3-943e-7340afe46839";
        when(runs.chapters(31L)).thenReturn(List.of(
                new BookCreationRunMapper.Chapter(KEY, 5, "READY", 1, 70L, "COMPLETED", null, 19L, 17L, "旧稿", true, 1600),
                new BookCreationRunMapper.Chapter(second, 6, "READY", 1, 71L, "COMPLETED", null, 20L, 18L, "后章", true, 1600)));
        when(dependencies.byRun(31L)).thenReturn(List.of(
                new com.linpj.novel.create.module.creation.mapper.BookDependencyMapper.Dependency(1, 31, "CHAPTER", 6,
                        "WIKI", "wiki:77", null, "{\"sourceVersion\":\"1\"}")));
        NovelWikiPage page = new NovelWikiPage();
        page.setId(77L);
        page.setVersion(2);
        when(wikiPages.listPages(8L, null, "ALL")).thenReturn(List.of(page));

        var impact = service.impact(run, KEY);

        assertEquals(List.of(6), impact.laterCandidates());
        assertFalse(impact.conservative());
    }

    @Test
    void unchangedWikiPageKeepsTheDependentCandidateValid() {
        var run = BookRunAdvancerTest.run("READY", true, null);
        String second = "9017eb32-dfd4-45c3-943e-7340afe46839";
        when(runs.chapters(31L)).thenReturn(List.of(
                new BookCreationRunMapper.Chapter(KEY, 5, "READY", 1, 70L, "COMPLETED", null, 19L, 17L, "旧稿", true, 1600),
                new BookCreationRunMapper.Chapter(second, 6, "READY", 1, 71L, "COMPLETED", null, 20L, 18L, "后章", true, 1600)));
        when(dependencies.byRun(31L)).thenReturn(List.of(
                new com.linpj.novel.create.module.creation.mapper.BookDependencyMapper.Dependency(1, 31, "CHAPTER", 6,
                        "WIKI", "wiki:77", null, "{\"sourceVersion\":\"1\"}")));
        NovelWikiPage page = new NovelWikiPage();
        page.setId(77L);
        page.setVersion(1);
        when(wikiPages.listPages(8L, null, "ALL")).thenReturn(List.of(page));

        var impact = service.impact(run, KEY);

        assertTrue(impact.laterCandidates().isEmpty());
        assertFalse(impact.conservative());
    }

    @Test
    void evidenceBackedRewriteInvalidatesOnlyAffectedOrdinals() {
        var run = BookRunAdvancerTest.run("READY", true, null);
        String second = "9017eb32-dfd4-45c3-943e-7340afe46839";
        when(runs.chapters(31L)).thenReturn(List.of(
                new BookCreationRunMapper.Chapter(KEY, 5, "READY", 1, 70L, "COMPLETED", null, 19L, 17L, "旧稿", true, 1600),
                new BookCreationRunMapper.Chapter(second, 6, "READY", 1, 71L, "COMPLETED", null, 20L, 18L, "后章", true, 1600)));
        when(dependencies.byRun(31L)).thenReturn(List.of(
                new com.linpj.novel.create.module.creation.mapper.BookDependencyMapper.Dependency(1, 31, "CHAPTER", 6,
                        "CHAPTER", "chapter:5", 5, null)));
        when(revisions.invalidateRewriteOrdinals(31L, List.of(5, 6), 5, 19L, "调整视角")).thenReturn(2);
        when(runs.transition(31L, 4L, "QUEUED", null, null)).thenReturn(1);

        service.rewrite(run, KEY, 19L, "调整视角", true);

        verify(revisions).cancelOrdinals(31L, List.of(5, 6));
        verify(revisions).invalidateRewriteOrdinals(31L, List.of(5, 6), 5, 19L, "调整视角");
        verify(revisions, never()).cancelSuffix(anyLong(), anyInt());
        verify(revisions, never()).invalidateRewrite(anyLong(), anyInt(), anyLong(), anyString());
    }

    @Test
    void anOlderReadyRunCannotTakeAnOccupiedBookSlot() {
        var run = BookRunAdvancerTest.run("READY", true, null);
        when(revisions.hasOtherActiveRun(8L, 31L)).thenReturn(true);
        assertThrows(BusinessException.class, () -> service.rewrite(run, KEY, 19, "反馈", true));
        assertThrows(BusinessException.class, () -> service.seal(run));
        verifyNoInteractions(runs, wakeup);
    }

    @Test
    void aStaleEarlierInputBlocksARewriteOfTheFollowingChapter() {
        var run = BookRunAdvancerTest.run("READY", true, null);
        String later = "9017eb32-dfd4-45c3-943e-7340afe46839";
        when(runs.chapters(31L)).thenReturn(List.of(
                new BookCreationRunMapper.Chapter(KEY, 5, "READY", 1, 70L, "COMPLETED", null, 19L, 17L, "旧稿", true, 1600),
                new BookCreationRunMapper.Chapter(later, 6, "READY", 1, 71L, "COMPLETED", null, 20L, 18L, "后章", true, 1600)));
        var item = mock(com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper.Item.class);
        when(inputs.lockConfirmedItem(31L, java.util.UUID.fromString(KEY))).thenReturn(item);
        when(inputs.freeze(item)).thenReturn(new BookCreationContextService.Frozen(99, "updated"));

        assertThrows(BusinessException.class, () -> service.rewrite(run, later, 20, "反馈", true));

        verify(revisions, never()).cancelSuffix(anyLong(), anyInt());
        verifyNoInteractions(wakeup);
    }

    @Test
    void stepRetryRequiresTheOriginalSnapshotAndKeepsTheExecutionIdentity() {
        var run = BookRunAdvancerTest.run("NEEDS_ATTENTION", true, null);
        when(runs.chapters(31L)).thenReturn(List.of(
                new BookCreationRunMapper.Chapter(KEY, 5, "NEEDS_ATTENTION", 2, 70L, "FAILED", "模型超时",
                        null, null, null, false, 1600)));
        assertThrows(BusinessException.class, () -> service.retryStep(run, KEY));
        verify(revisions, never()).reopenFailed(31L, 70L);
        when(inputs.matchesExecution(31L, java.util.UUID.fromString(KEY), 70L)).thenReturn(true);
        when(revisions.reopenFailed(31L, 70L)).thenReturn(1);
        when(revisions.resumeFailed(31L, KEY, 70L)).thenReturn(1);
        when(runs.transition(31L, 4L, "RUNNING", "WAITING_CHILD", null)).thenReturn(1);

        service.retryStep(run, KEY);

        verify(executions).requeueManualChapter(70L, 4L);
    }

    @Test
    void stepRetryWorksWhenRunIsPausedWithFailedChapter() {
        // 复现 2026-12-23 实测：任务被暂停（PAUSED）后章节面板仍展示「重试本章」，
        // 点击却被守卫以「当前整书任务不能恢复章节步骤」拒绝——前端按章节状态展示按钮，
        // PAUSED + 章节 FAILED 与 NEEDS_ATTENTION 同属可恢复失败，应同样放行。
        var run = BookRunAdvancerTest.run("PAUSED", true, null);
        when(runs.chapters(31L)).thenReturn(List.of(
                new BookCreationRunMapper.Chapter(KEY, 5, "NEEDS_ATTENTION", 2, 70L, "FAILED", "模型超时",
                        null, null, null, false, 1600)));
        when(inputs.matchesExecution(31L, java.util.UUID.fromString(KEY), 70L)).thenReturn(true);
        when(revisions.reopenFailed(31L, 70L)).thenReturn(1);
        when(revisions.resumeFailed(31L, KEY, 70L)).thenReturn(1);
        when(runs.transition(31L, 4L, "RUNNING", "WAITING_CHILD", null)).thenReturn(1);

        service.retryStep(run, KEY);

        verify(revisions).reopenFailed(31L, 70L);
        verify(executions).requeueManualChapter(70L, 4L);
    }
}
