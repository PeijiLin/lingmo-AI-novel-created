package com.linpj.novel.create.module.book.service.impl;


import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.linpj.novel.create.common.constant.CacheConsts;
import com.linpj.novel.create.module.book.mapper.BookCategoryMapper;
import com.linpj.novel.create.module.book.pojo.BookCategory;
import com.linpj.novel.create.module.book.pojo.BookCategoryVo;
import com.linpj.novel.create.module.book.service.BookCategoryService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.SerializationException;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
* @author HL
* @description 针对表【book_category(小说类别)】的数据库操作Service实现
* @createDate 2025-09-09 19:56:18
*/
@Slf4j
@Service
public class BookCategoryServiceImpl extends ServiceImpl<BookCategoryMapper, BookCategory>
    implements BookCategoryService {

    /** 分类缓存有效期（避免库表重建或后台修改分类后长期滞留旧 ID） */
    private static final Duration CACHE_TTL = Duration.ofHours(1);

    /** Redis模板 */
    private final RedisTemplate<String, Object> redisTemplate;

    public BookCategoryServiceImpl(RedisTemplate<String, Object> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public Map<String, List<BookCategoryVo>> queryBookCategories() {
        String categoryKey = CacheConsts.REDIS_CACHE_PREFIX + "categories";
        if (Boolean.TRUE.equals(redisTemplate.hasKey(categoryKey))) {
            try {
                Object cached = redisTemplate.opsForValue().get(categoryKey);
                if (cached instanceof Map<?, ?>) {
                    return (Map<String, List<BookCategoryVo>>) cached;
                }
            } catch (SerializationException | ClassCastException e) {
                log.warn("分类缓存反序列化失败，已清除旧缓存并重建: {}", categoryKey, e);
                redisTemplate.delete(categoryKey);
            }
        }
        List<BookCategoryVo> list = this.list().stream().map(category -> {
            BookCategoryVo vo = new BookCategoryVo();
            vo.setId(category.getId());
            vo.setWorkDirection(category.getWorkDirection());
            vo.setCategoryName(category.getName());
            return vo;
        }).toList();
        Map<String, List<BookCategoryVo>> map = list.stream()
                .filter(vo -> vo.getWorkDirection() != null && !vo.getWorkDirection().isBlank())
                .collect(Collectors.groupingBy(BookCategoryVo::getWorkDirection));
        redisTemplate.opsForValue().set(categoryKey, map, CACHE_TTL);
        return map;
    }
}




