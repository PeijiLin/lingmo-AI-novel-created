package com.linpj.novel.create.module.book.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.linpj.novel.create.module.book.pojo.BookCommentAddRequest;
import com.linpj.novel.create.module.book.pojo.BookComment;
import com.linpj.novel.create.module.book.pojo.BookCommentVo;

/**
 * 书籍评论+评分（C2）：发表/删除评论并联动 book_info 的 score（总分 10 制）与 commentCount。
 * 评分唯一性：同一用户对同一本书的重复评分改为更新原评分行。
 *
 * @author HL
 */
public interface BookCommentService extends IService<BookComment> {

    /** 添加评论 */
    BookCommentVo addComment(Long userId, Long bookId, BookCommentAddRequest request);

    /** 删除评论 */
    void deleteComment(Long userId, Long commentId);

    /** 列出评论 */
    Page<BookCommentVo> listComments(Long bookId, Long chapterId, long pageNum, long pageSize, Long currentUserId);
}
