package com.linpj.novel.create.module.book.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.linpj.novel.create.common.constant.CacheConsts;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.mapper.BookContentMapper;
import com.linpj.novel.create.module.book.mapper.BookInfoMapper;
import com.linpj.novel.create.module.book.pojo.BookChapter;
import com.linpj.novel.create.module.book.pojo.BookContent;
import com.linpj.novel.create.module.book.pojo.BookContentVo;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookContentService;
import com.linpj.novel.create.common.utils.ChapterText;
import org.springframework.beans.BeanUtils;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
* @author HL
* @description 针对表【book_content(小说章节内容)】的数据库操作Service实现
* @createDate 2025-09-09 19:57:42
*/
@Service
public class BookContentServiceImpl extends ServiceImpl<BookContentMapper, BookContent>
    implements BookContentService {

    /** Redis模板 */
    private final RedisTemplate<String, Object> redisTemplate;
    /** 书籍章节服务 */
    private final BookChapterService bookChapterService;
    /** 书籍信息映射器 */
    private final BookInfoMapper bookInfoMapper;

    public BookContentServiceImpl(RedisTemplate<String, Object> redisTemplate, BookChapterService bookChapterService,
                                  BookInfoMapper bookInfoMapper) {
        this.redisTemplate = redisTemplate;
        this.bookChapterService = bookChapterService;
        this.bookInfoMapper = bookInfoMapper;
    }

    @Override
    public BookContentVo queryBookContentById(Long chapterId) {
        if (chapterId == null || chapterId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }

        // 构建缓存键
        String cacheKey = CacheConsts.BOOK_CONTENT_CACHE_KEY + chapterId;
        // 尝试从缓存获取
        Object cached = redisTemplate.opsForValue().get(cacheKey);
        if (cached instanceof BookContentVo cachedContent) {
            return cachedContent;
        }
        if ("".equals(cached)) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "章节内容不存在");
        }

        // 缓存未命中，查询数据库
        BookContent bookContent = this.getOne(new LambdaQueryWrapper<BookContent>()
                .eq(BookContent::getChapterId, chapterId));

        if (bookContent == null || ChapterText.isEmpty(bookContent.getContent())) {
            // 将空结果缓存，防止缓存穿透
            redisTemplate.opsForValue().set(cacheKey, "", Duration.ofMinutes(5));
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "章节内容不存在");
        }

        // 父书可见性（DB 路径）：章节缺失（孤儿正文）或父书已软删（@TableLogic 下 selectById 为 null）一律不可读；
        // 测试书按 T5 展示治理只影响发现/搜索/排行，直达阅读不受影响，故不在此拦截。
        // 缓存命中路径不查父书，靠删书时主动清理正文缓存兜底（见 BookInfoServiceImpl.clearStatusChangeCaches）。
        BookChapter chapter = bookChapterService == null ? null : bookChapterService.getById(chapterId);
        if (chapter == null || chapter.getBookId() == null
                || bookInfoMapper == null || bookInfoMapper.selectById(chapter.getBookId()) == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "章节内容不存在");
        }

        BookContentVo bookContentVo = new BookContentVo();
        BeanUtils.copyProperties(bookContent, bookContentVo);

        // 存入缓存
        redisTemplate.opsForValue().set(cacheKey, bookContentVo, Duration.ofHours(1));
        return bookContentVo;
    }
}




