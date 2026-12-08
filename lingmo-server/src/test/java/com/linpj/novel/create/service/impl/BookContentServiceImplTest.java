package com.linpj.novel.create.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.service.BookChapterService;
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

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        ValueOperations<String, Object> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(any())).thenReturn(null);
        service = spy(new BookContentServiceImpl(redis, mock(BookChapterService.class)));
    }

    @Test
    void missingContentIsNotFound() {
        doReturn(null).when(service).getOne(any(Wrapper.class));

        BusinessException ex = assertThrows(BusinessException.class, () -> service.queryBookContentById(999L));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), ex.getCode());
    }
}
