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

    static LambdaQueryWrapper<BookChapter> readableChapters(Long bookId) {
        // Match ChapterText.isEmpty for stored plain text. Keep the count query filtered as well.
        return new LambdaQueryWrapper<BookChapter>()
                .eq(BookChapter::getBookId, bookId)
                .exists("""
                        SELECT 1 FROM book_content bc
                        WHERE bc.chapter_id = book_chapter.id AND translate(bc.content,
                        U&'\\0009\\000A\\000B\\000C\\000D\\0020\\0085\\00A0\\1680\\2000\\2001\\2002\\2003\\2004\\2005\\2006\\2007\\2008\\2009\\200A\\2028\\2029\\202F\\205F\\3000\\200B\\FEFF',
                        '') <> ''
                        """)
                .orderByAsc(BookChapter::getChapterNum);
    }
}




