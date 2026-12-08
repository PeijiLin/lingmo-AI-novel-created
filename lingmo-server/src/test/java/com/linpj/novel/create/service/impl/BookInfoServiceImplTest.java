package com.linpj.novel.create.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linpj.novel.create.pojo.dto.BookCreateRequest;
import com.linpj.novel.create.pojo.dto.BookPageRequest;
import com.linpj.novel.create.context.UserStatusContext;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.pojo.entity.AuthorInfo;
import com.linpj.novel.create.pojo.entity.BookInfo;
import com.linpj.novel.create.pojo.vo.BookInfoListVo;
import com.linpj.novel.create.service.AuthorInfoService;
import com.linpj.novel.create.service.BookChapterService;
import com.linpj.novel.create.service.BookContentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BookInfoServiceImplTest {

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private AuthorInfoService authorInfoService;

    @Mock
    private BookChapterService bookChapterService;

    @Mock
    private BookContentService bookContentService;

    private BookInfoServiceImpl service;

    @BeforeEach
    void setUp() {
        UserStatusContext.set("userId", 7L);
        service = spy(new BookInfoServiceImpl(redisTemplate, authorInfoService,
                bookChapterService, bookContentService));
    }

    @AfterEach
    void clearUser() {
        UserStatusContext.clear();
    }

    @Test
    void rejectsCreatingBookUnderAnotherAuthorsIdentity() {
        AuthorInfo author = new AuthorInfo();
        author.setId(5L);
        author.setUserId(8L);
        when(authorInfoService.getById(5L)).thenReturn(author);
        doReturn(true).when(service).save(any(BookInfo.class));
        BookCreateRequest request = new BookCreateRequest();
        request.setBookName("新作品");
        request.setAuthorId(5L);

        assertEquals(ErrorCode.FORBIDDEN_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> service.createBook(request)).getCode());
        verify(service, org.mockito.Mockito.never()).save(any(BookInfo.class));
    }

    @Test
    void 作品方向为空时按男频兜底() {
        AuthorInfo author = new AuthorInfo();
        author.setId(5L);
        author.setUserId(7L);
        author.setPenName("123");
        when(authorInfoService.getById(5L)).thenReturn(author);
        doReturn(true).when(service).save(any(BookInfo.class));

        BookCreateRequest request = new BookCreateRequest();
        request.setBookName("邀请码修复验证");
        request.setAuthorId(5L);
        request.setWorkDirection(null);

        BookInfoListVo result = service.createBook(request);

        assertEquals("男频", result.getWorkDirection());
        ArgumentCaptor<BookInfo> captor = ArgumentCaptor.forClass(BookInfo.class);
        verify(service).save(captor.capture());
        assertEquals("男频", captor.getValue().getWorkDirection());
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageSizeNonPositiveIsRejected() {
        BookPageRequest zero = new BookPageRequest();
        zero.setPageNum(1);
        zero.setPageSize(0);
        BusinessException ex = assertThrows(BusinessException.class, () -> service.pageBookList(zero));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());

        BookPageRequest negative = new BookPageRequest();
        negative.setPageNum(1);
        negative.setPageSize(-5);
        assertThrows(BusinessException.class, () -> service.pageBookList(negative));
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageNumBelowOneClampedToFirstPage() {
        ValueOperations<String, Object> values = org.mockito.Mockito.mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(values);
        when(values.get(any())).thenReturn(null);
        Page<BookInfo> empty = new Page<>(1, 10);
        empty.setTotal(0);
        doReturn(empty).when(service).page(any(Page.class), any(LambdaQueryWrapper.class));

        BookPageRequest req = new BookPageRequest();
        req.setPageNum(0);
        req.setPageSize(10);

        assertEquals(1, service.pageBookList(req).getCurrent());
    }

    @Test
    @SuppressWarnings("unchecked")
    void repeatedReadingCountWithinWindowCountedOnce() {
        ValueOperations<String, Object> values = org.mockito.Mockito.mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(any(), any(), org.mockito.ArgumentMatchers.<Duration>any()))
                .thenReturn(true, false);
        BookInfo book = new BookInfo();
        book.setId(11L);
        book.setVisitCount(5L);
        doReturn(book).when(service).getById(11L);
        doReturn(true).when(service).updateById(any(BookInfo.class));

        service.incrementReadingCount(11L);
        service.incrementReadingCount(11L);

        verify(service, org.mockito.Mockito.times(1)).updateById(any(BookInfo.class));
    }
}
