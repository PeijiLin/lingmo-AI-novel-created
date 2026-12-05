package com.linpj.novel.create.mapper.novel;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linpj.novel.create.pojo.entity.BookChapter;

/**
* @author HL
* @description 针对表【book_chapter(小说章节)】的数据库操作Mapper
* @createDate 2025-09-09 19:57:42
* @Entity generator.domain.BookChapter
*/
public interface BookChapterMapper extends BaseMapper<BookChapter> {

    String BLANK_CHARS = "chr(9)||chr(10)||chr(11)||chr(12)||chr(13)||chr(32)||chr(133)||chr(160)"
            + "||chr(5760)||chr(8192)||chr(8193)||chr(8194)||chr(8195)||chr(8196)||chr(8197)||chr(8198)"
            + "||chr(8199)||chr(8200)||chr(8201)||chr(8202)||chr(8232)||chr(8233)||chr(8239)||chr(8287)"
            + "||chr(12288)||chr(8203)||chr(65279)";

    static LambdaQueryWrapper<BookChapter> readableChapters(Long bookId) {
        // Match ChapterText.isEmpty for stored plain text. Keep the count query filtered as well.
        return new LambdaQueryWrapper<BookChapter>()
                .eq(BookChapter::getBookId, bookId)
                .exists("""
                        SELECT 1 FROM book_content bc
                        WHERE bc.chapter_id = book_chapter.id AND translate(bc.content, %s, '') <> ''
                        """.formatted(BLANK_CHARS))
                .orderByAsc(BookChapter::getChapterNum);
    }
}




