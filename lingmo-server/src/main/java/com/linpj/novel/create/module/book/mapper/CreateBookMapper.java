package com.linpj.novel.create.module.book.mapper;

import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.AutomapConstructor;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.Date;
import java.util.List;

/**
* @author HL
* @description 针对表【create_book】的数据库操作Mapper
* @createDate 2025-09-14 16:43:21
* @Entity com.linpj.novel.create.module.book.pojo.CreateBook
*/
public interface CreateBookMapper extends BaseMapper<CreateBook> {

    /** 单本作品草稿聚合行（不含 content JSONB 正文）。 */
    record DraftSummaryRow(long bookId, int chapterCount, long totalWordCount,
                           long latestChapterId, int latestChapterNumber, String latestChapterTitle,
                           int latestChapterWordCount, Instant latestChapterUpdatedTime) {
        @AutomapConstructor
        public DraftSummaryRow {}
    }

    /** 按作品 ID 批量聚合草稿数、总字数及最新更新草稿元数据。 */
    List<DraftSummaryRow> summarizeDraftsByBookIds(@Param("bookIds") List<Long> bookIds);

    /** 记录发布记录 */
    int recordPublication(@Param("draftId") Long draftId, @Param("revision") Long revision,
                          @Param("publishedTime") Date publishedTime);
}




