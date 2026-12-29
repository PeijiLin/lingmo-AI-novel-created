package com.linpj.novel.create.module.book.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.linpj.novel.create.common.constant.CacheConsts;
import com.linpj.novel.create.module.book.pojo.BookCategory;
import com.linpj.novel.create.module.book.pojo.BookCategoryVo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.serializer.SerializationException;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BookCategoryServiceImplTest {

    private static final String CACHE_KEY = CacheConsts.REDIS_CACHE_PREFIX + "categories";

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private ValueOperations<String, Object> valueOperations;

    private BookCategoryServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new BookCategoryServiceImpl(redisTemplate));
    }

    @Test
    void 旧缓存反序列化失败时删除缓存并从数据库重建() {
        BookCategory category = new BookCategory();
        category.setId(1L);
        category.setWorkDirection("男频");
        category.setName("玄幻");

        when(redisTemplate.hasKey(CACHE_KEY)).thenReturn(true);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString()))
                .thenThrow(new SerializationException("Unrecognized field \"name\""));
        doReturn(List.of(category)).when(service).list(any(Wrapper.class));

        Map<String, List<BookCategoryVo>> result = service.queryBookCategories();

        assertEquals("玄幻", result.get("男频").get(0).getCategoryName());
        verify(redisTemplate).delete(CACHE_KEY);
        verify(valueOperations).set(org.mockito.ArgumentMatchers.eq(CACHE_KEY), any(),
                org.mockito.ArgumentMatchers.eq(Duration.ofHours(1)));
    }

    @Test
    void 缓存可反序列化时直接返回且不查库() {
        BookCategoryVo vo = new BookCategoryVo();
        vo.setId(1L);
        vo.setWorkDirection("男频");
        vo.setCategoryName("玄幻");
        Map<String, List<BookCategoryVo>> cached = Map.of("男频", List.of(vo));

        when(redisTemplate.hasKey(CACHE_KEY)).thenReturn(true);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenReturn(cached);

        Map<String, List<BookCategoryVo>> result = service.queryBookCategories();

        assertSame(cached, result);
        verify(service, never()).list(any(Wrapper.class));
        verify(redisTemplate, never()).delete(anyString());
    }
}
