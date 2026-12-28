package com.linpj.novel.create.module.book.service;


import com.baomidou.mybatisplus.extension.service.IService;
import com.linpj.novel.create.module.book.pojo.BookContent;
import com.linpj.novel.create.module.book.pojo.BookContentVo;

/**
* @author HL
* @description 针对表【book_content(小说章节内容)】的数据库操作Service
* @createDate 2025-09-09 19:57:42
*/
public interface BookContentService extends IService<BookContent> {

    /** 按ID查询书籍内容 */
    BookContentVo queryBookContentById(Long chapterId);
}
