package com.linpj.novel.create.module.book.service;


import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.linpj.novel.create.module.book.pojo.ChapterPageRequest;
import com.linpj.novel.create.module.book.pojo.BookChapter;
import com.linpj.novel.create.module.book.pojo.BookChapterVo;

import java.util.List;

/**
* @author HL
* @description 针对表【book_chapter(小说章节)】的数据库操作Service
* @createDate 2025-09-09 19:57:42
*/
public interface BookChapterService extends IService<BookChapter> {

    /** 按ID查询书籍章节 */
    Page<BookChapterVo> queryBookChapterById(ChapterPageRequest chapterPageRequest);

    /** 列出可读 */
    List<BookChapter> listReadable(Long bookId);
}
