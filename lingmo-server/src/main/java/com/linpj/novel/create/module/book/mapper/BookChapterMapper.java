package com.linpj.novel.create.module.book.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linpj.novel.create.module.book.pojo.BookChapter;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
* @author HL
* @description 针对表【book_chapter(小说章节)】的数据库操作Mapper
* @createDate 2025-09-09 19:57:42
* @Entity generator.domain.BookChapter
*/
public interface BookChapterMapper extends BaseMapper<BookChapter> {

    /** 选择可读页面 */
    List<BookChapter> selectReadablePage(Page<BookChapter> page, @Param("bookId") Long bookId);

    /** 选择可读 */
    List<BookChapter> selectReadable(@Param("bookId") Long bookId);
}




