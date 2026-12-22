package com.linpj.novel.create.module.book.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.mapper.BookChapterMapper;
import com.linpj.novel.create.module.book.pojo.ChapterPageRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 章节分页归一：负 pageSize 不得被 MyBatis-Plus 当不限量全量返回；null 走缺省；超大值钳制。 */
class BookChapterServiceImplTest {

    private BookChapterServiceImpl service;
    private BookChapterMapper mapper;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        ValueOperations<String, Object> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(any())).thenReturn(null);
        service = spy(new BookChapterServiceImpl(redis));
        mapper = mock(BookChapterMapper.class);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        when(mapper.selectReadablePage(any(Page.class), anyLong())).thenReturn(List.of());
    }

    private ChapterPageRequest request(Integer pageNum, Integer pageSize) {
        ChapterPageRequest request = new ChapterPageRequest();
        request.setBookInfoId(1L);
        request.setPageNum(pageNum);
        request.setPageSize(pageSize);
        return request;
    }

    @Test
    void negativePageSizeRejected() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.queryBookChapterById(request(1, -1)));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
        verify(mapper, never()).selectReadablePage(any(), anyLong());
    }

    @Test
    void nullPagingParamsFallBackToDefaults() {
        service.queryBookChapterById(request(null, null));

        ArgumentCaptor<Page> captor = ArgumentCaptor.forClass(Page.class);
        verify(mapper).selectReadablePage(captor.capture(), anyLong());
        assertEquals(1, captor.getValue().getCurrent());
        assertEquals(10, captor.getValue().getSize());
    }

    @Test
    void oversizedPageSizeClampedAndPageNumFloored() {
        service.queryBookChapterById(request(0, 100000));

        ArgumentCaptor<Page> captor = ArgumentCaptor.forClass(Page.class);
        verify(mapper).selectReadablePage(captor.capture(), anyLong());
        assertEquals(1, captor.getValue().getCurrent());
        assertEquals(500, captor.getValue().getSize());
    }
}
