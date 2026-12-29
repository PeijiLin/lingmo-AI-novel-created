package com.linpj.novel.create.module.book.service;

import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.book.pojo.BookInfoListVo;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.book.pojo.WorkbenchSummaryVo;
import com.linpj.novel.create.module.book.service.impl.CreateBookServiceImpl;
import com.linpj.novel.create.module.creation.messaging.producer.CreationEventProducer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 工作台聚合摘要服务与章节更新时间修复单元测试。 */
@ExtendWith(MockitoExtension.class)
class WorkbenchSummaryServiceTest {

    @Mock
    private BookInfoService bookInfoService;
    @Mock
    private CreateBookMapper createBookMapper;
    @Mock
    private WorkbenchRunSummaryProvider runSummaryProvider;
    @Mock
    private RedisTemplate<String, Object> redisTemplate;
    @Mock
    private CreationEventProducer creationEventProducer;
    @Mock
    private BookChapterService bookChapterService;

    private BookInfoListVo book(long id) {
        BookInfoListVo vo = new BookInfoListVo();
        vo.setId(id);
        return vo;
    }

    @Test
    void emptyBooks_shortCircuitsWithoutCallingDraftOrRunQueries() {
        WorkbenchSummaryService service = new WorkbenchSummaryService(bookInfoService, createBookMapper);
        service.setRunSummaryProvider(runSummaryProvider);
        when(bookInfoService.queryBookListByAuthorId(42L)).thenReturn(List.of());

        WorkbenchSummaryVo result = service.summarizeForUser(42L);

        assertEquals(new WorkbenchSummaryVo(null, List.of()), result);
        verifyNoInteractions(createBookMapper, runSummaryProvider);
    }

    @Test
    void aggregatesDraftCountsTotalWordsAndPicksNewestLastEditedBookId() {
        WorkbenchSummaryService service = new WorkbenchSummaryService(bookInfoService, createBookMapper);
        service.setRunSummaryProvider(runSummaryProvider);
        when(bookInfoService.queryBookListByAuthorId(7L)).thenReturn(List.of(book(10L), book(20L)));

        Instant older = Instant.parse("2026-12-20T08:00:00Z");
        Instant newer = Instant.parse("2026-12-29T06:00:00Z");
        when(createBookMapper.summarizeDraftsByBookIds(List.of(10L, 20L))).thenReturn(List.of(
                new CreateBookMapper.DraftSummaryRow(10L, 3, 4500L, 103L, 3, "旧章", 1200, older),
                new CreateBookMapper.DraftSummaryRow(20L, 5, 9800L, 205L, 5, "新章", 2100, newer)
        ));
        WorkbenchSummaryVo.ActiveRun run10 = new WorkbenchSummaryVo.ActiveRun(
                90L, "RUNNING", null, 1, 5, 5, 2, 1, 0);
        when(runSummaryProvider.findActiveRuns(List.of(10L, 20L))).thenReturn(Map.of(10L, run10));

        WorkbenchSummaryVo result = service.summarizeForUser(7L);

        assertEquals(20L, result.lastEditedBookId());
        assertEquals(2, result.items().size());

        WorkbenchSummaryVo.BookSummary first = result.items().get(0);
        assertEquals(10L, first.bookId());
        assertEquals(3, first.chapterCount());
        assertEquals(4500L, first.totalWordCount());
        assertEquals(new WorkbenchSummaryVo.LatestChapter(103L, 3, "旧章", 1200, older), first.latestChapter());
        assertEquals(run10, first.activeRun());

        WorkbenchSummaryVo.BookSummary second = result.items().get(1);
        assertEquals(20L, second.bookId());
        assertEquals(5, second.chapterCount());
        assertEquals(9800L, second.totalWordCount());
        assertEquals(new WorkbenchSummaryVo.LatestChapter(205L, 5, "新章", 2100, newer), second.latestChapter());
        assertNull(second.activeRun());

        verify(createBookMapper, times(1)).summarizeDraftsByBookIds(List.of(10L, 20L));
        verify(runSummaryProvider, times(1)).findActiveRuns(List.of(10L, 20L));
    }

    @Test
    void nullRunProvider_returnsNullActiveRuns_withoutError() {
        WorkbenchSummaryService service = new WorkbenchSummaryService(bookInfoService, createBookMapper);
        when(bookInfoService.queryBookListByAuthorId(7L)).thenReturn(List.of(book(10L)));
        Instant t = Instant.parse("2026-12-28T10:00:00Z");
        when(createBookMapper.summarizeDraftsByBookIds(List.of(10L))).thenReturn(List.of(
                new CreateBookMapper.DraftSummaryRow(10L, 1, 800L, 101L, 1, "第一章", 800, t)
        ));

        WorkbenchSummaryVo result = service.summarizeForUser(7L);

        assertEquals(10L, result.lastEditedBookId());
        assertEquals(1, result.items().size());
        assertNull(result.items().get(0).activeRun());
    }

    @Test
    void noDrafts_fallsBackToNewestActiveRunForLastEditedBookId() {
        WorkbenchSummaryService service = new WorkbenchSummaryService(bookInfoService, createBookMapper);
        service.setRunSummaryProvider(runSummaryProvider);
        when(bookInfoService.queryBookListByAuthorId(9L)).thenReturn(List.of(book(10L), book(20L)));
        when(createBookMapper.summarizeDraftsByBookIds(List.of(10L, 20L))).thenReturn(List.of());
        WorkbenchSummaryVo.ActiveRun olderRun = new WorkbenchSummaryVo.ActiveRun(
                55L, "WAITING_CONFIRMATION", "PLAN_CONFIRM", 1, 10, 10, 0, 0, 0);
        WorkbenchSummaryVo.ActiveRun newerRun = new WorkbenchSummaryVo.ActiveRun(
                88L, "RUNNING", null, 1, 6, 6, 1, 0, 0);
        when(runSummaryProvider.findActiveRuns(List.of(10L, 20L)))
                .thenReturn(Map.of(10L, olderRun, 20L, newerRun));

        WorkbenchSummaryVo result = service.summarizeForUser(9L);

        assertEquals(20L, result.lastEditedBookId());
        assertEquals(0, result.items().get(0).chapterCount());
        assertEquals(0L, result.items().get(0).totalWordCount());
        assertNull(result.items().get(0).latestChapter());
        assertEquals(olderRun, result.items().get(0).activeRun());
        assertEquals(newerRun, result.items().get(1).activeRun());
    }

    @Test
    void runProviderThrows_degradesActiveRunToNullWithoutFailing() {
        WorkbenchSummaryService service = new WorkbenchSummaryService(bookInfoService, createBookMapper);
        service.setRunSummaryProvider(runSummaryProvider);
        when(bookInfoService.queryBookListByAuthorId(9L)).thenReturn(List.of(book(10L)));
        when(createBookMapper.summarizeDraftsByBookIds(List.of(10L))).thenReturn(null);
        when(runSummaryProvider.findActiveRuns(List.of(10L))).thenThrow(new IllegalStateException("db down"));

        WorkbenchSummaryVo result = service.summarizeForUser(9L);

        assertNull(result.lastEditedBookId());
        assertEquals(1, result.items().size());
        assertNull(result.items().get(0).activeRun());
        assertEquals(0, result.items().get(0).chapterCount());
    }

    @Test
    void updateCreateBook_stampsUpdatedTime() {
        CreateBookServiceImpl createBookService = spy(new CreateBookServiceImpl(
                redisTemplate, bookInfoService, creationEventProducer, bookChapterService));
        doReturn(true).when(createBookService).updateById(any(CreateBook.class));

        Date before = new Date();
        CreateBook patch = new CreateBook();
        patch.setId(11L);
        patch.setBookId(6L);
        patch.setTitle("夜雨");
        createBookService.updateCreateBook(patch);
        Date after = new Date();

        ArgumentCaptor<CreateBook> captor = ArgumentCaptor.forClass(CreateBook.class);
        verify(createBookService).updateById(captor.capture());
        Date stamped = captor.getValue().getUpdatedTime();
        assertNotNull(stamped, "updateCreateBook 必须刷新 updatedTime");
        assertTrue(!stamped.before(before) && !stamped.after(after),
                "updatedTime 应落在调用时间窗内");
        verify(creationEventProducer, never()).sendChapterFinalized(any());
    }
}
