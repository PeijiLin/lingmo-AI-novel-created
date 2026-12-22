package com.linpj.novel.create.module.creation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.linpj.novel.create.module.creation.mapper.NovelChapterOutlineMapper;
import com.linpj.novel.create.module.creation.entity.NovelChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.service.ChapterOutlineStoreService;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.stereotype.Service;

/**
 * 章节大纲账本服务实现
 *
 * @author HL
 */
@Service
public class ChapterOutlineStoreServiceImpl extends ServiceImpl<NovelChapterOutlineMapper, NovelChapterOutline>
        implements ChapterOutlineStoreService {

    @Override
    public void saveOutline(Long bookId, Long chapterId, ChapterOutline outline) {
        if (bookId == null || outline == null) {
            return;
        }
        Integer currentVersion = this.list(new LambdaQueryWrapper<NovelChapterOutline>()
                        .eq(NovelChapterOutline::getBookId, bookId)
                        .orderByDesc(NovelChapterOutline::getVersion)
                        .last("LIMIT 1"))
                .stream().findFirst().map(NovelChapterOutline::getVersion).orElse(0);

        NovelChapterOutline record = new NovelChapterOutline();
        record.setBookId(bookId);
        record.setChapterId(chapterId);
        record.setOutline(outline);
        record.setVersion(currentVersion.intValue() + 1);
        this.save(record);
    }

    @Override
    public ChapterOutline loadLatest(Long bookId) {
        if (bookId == null) {
            return null;
        }
        return this.list(new LambdaQueryWrapper<NovelChapterOutline>()
                        .eq(NovelChapterOutline::getBookId, bookId)
                        .orderByDesc(NovelChapterOutline::getId)
                        .last("LIMIT 1"))
                .stream().findFirst()
                .map(record -> JsonUtil.fromJson(JsonUtil.toJson(record.getOutline()), ChapterOutline.class))
                .orElse(null);
    }

    @Override
    public ChapterOutline loadLatest(Long bookId, Long chapterId) {
        if (bookId == null || chapterId == null) {
            return null;
        }
        return this.list(new LambdaQueryWrapper<NovelChapterOutline>()
                        .eq(NovelChapterOutline::getBookId, bookId)
                        .eq(NovelChapterOutline::getChapterId, chapterId)
                        .orderByDesc(NovelChapterOutline::getId)
                        .last("LIMIT 1"))
                .stream().findFirst()
                .map(record -> JsonUtil.fromJson(JsonUtil.toJson(record.getOutline()), ChapterOutline.class))
                .orElse(null);
    }
}
