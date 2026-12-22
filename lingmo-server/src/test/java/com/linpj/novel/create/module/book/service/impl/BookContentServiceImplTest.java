package com.linpj.novel.create.module.book.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.mapper.BookInfoMapper;
import com.linpj.novel.create.module.book.entity.BookChapter;
import com.linpj.novel.create.module.book.entity.BookContent;
import com.linpj.novel.create.module.book.entity.BookInfo;
import com.linpj.novel.create.module.book.service.BookChapterService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/** BUG-14 回归：章节内容不存在应返回 40400，而不是 code=200 的空 data。 */
class BookContentServiceImplTest {

    private BookContentServiceImpl service;
    private BookChapterService chapterService;
    private BookInfoMapper bookInfoMapper;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        ValueOperations<String, Object> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(any())).thenReturn(null);
        chapterService = mock(BookChapterService.class);
        bookInfoMapper = mock(BookInfoMapper.class);
        service = spy(new BookContentServiceImpl(redis, chapterService, bookInfoMapper));
    }

    @Test
    void missingContentIsNotFound() {
        doReturn(null).when(service).getOne(any(Wrapper.class));

        BusinessException ex = assertThrows(BusinessException.class, () -> service.queryBookContentById(999L));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), ex.getCode());
    }

    private BookContent contentOf(long chapterId) {
        BookContent content = new BookContent();
        content.setChapterId(chapterId);
        content.setContent("第一章正文。");
        return content;
    }

    private BookChapter chapterOf(long chapterId, long bookId) {
        BookChapter chapter = new BookChapter();
        chapter.setId(chapterId);
        chapter.setBookId(bookId);
        return chapter;
    }

    @Test
    void deletedBookChapterContentIsNotReadable() {
        doReturn(contentOf(11L)).when(service).getOne(any(Wrapper.class));
        when(chapterService.getById(11L)).thenReturn(chapterOf(11L, 9L));
        // @TableLogic 下已软删书籍 selectById 返回 null
        when(bookInfoMapper.selectById(9L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.queryBookContentById(11L));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), ex.getCode());
    }

    @Test
    void orphanContentWithoutChapterIsNotReadable() {
        doReturn(contentOf(12L)).when(service).getOne(any(Wrapper.class));
        when(chapterService.getById(12L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.queryBookContentById(12L));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), ex.getCode());
    }

    @Test
    void normalBookChapterContentIsReadable() {
        doReturn(contentOf(13L)).when(service).getOne(any(Wrapper.class));
        when(chapterService.getById(13L)).thenReturn(chapterOf(13L, 9L));
        BookInfo book = new BookInfo();
        book.setId(9L);
        when(bookInfoMapper.selectById(9L)).thenReturn(book);

        assertEquals("第一章正文。", service.queryBookContentById(13L).getContent());
    }
}
