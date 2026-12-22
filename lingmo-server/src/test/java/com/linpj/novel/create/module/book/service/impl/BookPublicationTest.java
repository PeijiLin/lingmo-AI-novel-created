package com.linpj.novel.create.module.book.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.book.dto.BookPublishRequest;
import com.linpj.novel.create.module.book.entity.BookChapter;
import com.linpj.novel.create.module.book.entity.BookContent;
import com.linpj.novel.create.module.book.entity.BookInfo;
import com.linpj.novel.create.module.book.entity.CreateBook;
import com.linpj.novel.create.module.user.service.AuthorInfoService;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookContentService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BookPublicationTest {
    private final BookChapterService chapters = mock(BookChapterService.class);
    private final BookContentService contents = mock(BookContentService.class);
    private final CreateBookMapper drafts = mock(CreateBookMapper.class);
    private final BookInfoServiceImpl service = spy(new BookInfoServiceImpl(
            mock(RedisTemplate.class), mock(AuthorInfoService.class), chapters, contents));

    BookPublicationTest() {
        ReflectionTestUtils.setField(service, "createBookMapper", drafts);
        BookInfo book = new BookInfo();
        book.setId(5L);
        doReturn(book).when(service).getOne(any(LambdaQueryWrapper.class));
    }

    @Test
    void 旧发布入口拒绝全是空白的草稿() {
        CreateBook draft = new CreateBook();
        draft.setId(61L);
        draft.setTitle("第1章");
        draft.setNumber(1);
        draft.setContent(" {\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\"}]}");
        when(drafts.selectList(any())).thenReturn(List.of(draft));

        assertThrows(BusinessException.class, () -> service.publishBook(5L));
        verifyNoInteractions(chapters, contents);
    }

    @Test
    void 选章中有过期版本时整批都不发布() {
        when(drafts.selectList(any())).thenReturn(List.of(draft(61L, 1), draft(62L, 2)));
        BookPublishRequest request = new BookPublishRequest(5L, List.of(
                new BookPublishRequest.ChapterVersion(61L, 2L),
                new BookPublishRequest.ChapterVersion(62L, 1L)));

        assertEquals(40900, assertThrows(BusinessException.class, () -> service.publishBook(request)).getCode());
        verifyNoInteractions(chapters, contents);
    }

    @Test
    void 只发布选中章且公开统计保留后面的已发布章() {
        when(drafts.selectList(any())).thenReturn(List.of(draft(61L, 1)));
        when(drafts.recordPublication(org.mockito.ArgumentMatchers.eq(61L),
                org.mockito.ArgumentMatchers.eq(2L), any(Date.class))).thenReturn(1);
        BookChapter laterChapter = new BookChapter();
        laterChapter.setId(91L);
        laterChapter.setChapterNum(2);
        laterChapter.setChapterName("已发布的第二章");
        laterChapter.setWordCount(8);
        laterChapter.setUpdateTime(new Date(1));
        BookChapter newlyPublished = new BookChapter();
        newlyPublished.setId(90L);
        newlyPublished.setWordCount(3);
        when(chapters.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(laterChapter));
        when(chapters.listReadable(5L)).thenReturn(List.of(newlyPublished, laterChapter));
        doAnswer(call -> {
            call.<BookChapter>getArgument(0).setId(90L);
            return true;
        }).when(chapters).save(any(BookChapter.class));
        when(contents.save(any(BookContent.class))).thenReturn(true);
        doReturn(true).when(service).updateById(any(BookInfo.class));

        service.publishBook(new BookPublishRequest(5L, List.of(new BookPublishRequest.ChapterVersion(61L, 2L))));

        ArgumentCaptor<BookChapter> publication = ArgumentCaptor.forClass(BookChapter.class);
        verify(chapters).save(publication.capture());
        assertEquals(61L, publication.getValue().getSourceDraftId());
        assertEquals(2L, publication.getValue().getSourceContentRevision());
        assertEquals(3, publication.getValue().getWordCount());
        ArgumentCaptor<BookInfo> book = ArgumentCaptor.forClass(BookInfo.class);
        verify(service).updateById(book.capture());
        assertEquals(11, book.getValue().getWordCount());
        assertEquals(91L, book.getValue().getLastChapterId());
        assertEquals(new Date(1), book.getValue().getLastChapterUpdateTime());
    }

    private static CreateBook draft(Long id, int number) {
        CreateBook draft = new CreateBook();
        draft.setId(id);
        draft.setBookId(5L);
        draft.setTitle("第" + number + "章");
        draft.setNumber(number);
        draft.setContent("你好 AI42");
        draft.setContentRevision(2L);
        draft.setWordCount(999);
        return draft;
    }
}
