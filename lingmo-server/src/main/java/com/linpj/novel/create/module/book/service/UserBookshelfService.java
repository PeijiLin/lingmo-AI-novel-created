package com.linpj.novel.create.module.book.service;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.module.book.pojo.BookShelfAddRequest;
import com.linpj.novel.create.module.book.pojo.UserBookshelf;
import com.linpj.novel.create.module.book.pojo.BookInfoListVo;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;

/**
* @author HL
* @description 针对表【user_bookshelf(用户书架)】的数据库操作Service
* @createDate 2025-09-14 14:29:24
*/
public interface UserBookshelfService extends IService<UserBookshelf> {

    /** 添加书籍 */
    Long addBook(BookShelfAddRequest bookShelfAddRequest);

    /** 当前用户书架分页列表（按最近加入优先） */
    Page<BookInfoListVo> listShelfBooks(Long userId, long pageNum, long pageSize);

    /**
     * 移出书架（A5）：只删 (userId, bookId) 本人行，不影响他人书架与书籍本身；
     * 不在架时幂等返回 false。userId 只认登录态传入值。
     *
     * @return 是否实际删除了书架行
     */
    boolean removeFromShelf(Long userId, Long bookId);
}
