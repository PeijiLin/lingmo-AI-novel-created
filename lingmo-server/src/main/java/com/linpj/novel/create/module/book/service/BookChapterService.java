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

    Page<BookChapterVo> queryBookChapterById(ChapterPageRequest chapterPageRequest);

    List<BookChapter> listReadable(Long bookId);
}
