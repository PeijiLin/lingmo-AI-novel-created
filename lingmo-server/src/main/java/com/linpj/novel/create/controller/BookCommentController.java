package com.linpj.novel.create.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linpj.novel.create.constant.BaseResponse;
import com.linpj.novel.create.constant.ResultUtils;
import com.linpj.novel.create.context.UserStatusContext;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.exception.ThrowsUtils;
import com.linpj.novel.create.pojo.dto.BookCommentAddRequest;
import com.linpj.novel.create.pojo.vo.BookCommentVo;
import com.linpj.novel.create.service.BookCommentService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 书籍评论+评分（C2）：所有端点只认登录态 userId，不信任请求参数。
 *
 * @author HL
 */
@RestController
@RequestMapping("/book")
public class BookCommentController {

    private final BookCommentService bookCommentService;

    public BookCommentController(BookCommentService bookCommentService) {
        this.bookCommentService = bookCommentService;
    }

    private Long requireCurrentUserId() {
        Long userId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        return userId;
    }

    /** 评论列表（整书评论为主，chapterId 非空时只看该章评论） */
    @GetMapping("/{bookId}/comments")
    public BaseResponse<Page<BookCommentVo>> listComments(
            @PathVariable("bookId") Long bookId,
            @RequestParam(required = false) Long chapterId,
            @RequestParam(defaultValue = "1") Long pageNum,
            @RequestParam(defaultValue = "20") Long pageSize) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的作品ID");
        Long currentUserId = requireCurrentUserId();
        long num = pageNum == null ? 1L : pageNum;
        long size = pageSize == null ? 20L : pageSize;
        return ResultUtils.success(bookCommentService.listComments(bookId, chapterId, num, size, currentUserId));
    }

    /** 发表评论（可带整书评分；重复评分改为更新） */
    @PostMapping("/{bookId}/comment")
    public BaseResponse<BookCommentVo> addComment(@PathVariable("bookId") Long bookId,
                                                  @RequestBody BookCommentAddRequest request) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的作品ID");
        Long currentUserId = requireCurrentUserId();
        return ResultUtils.success(bookCommentService.addComment(currentUserId, bookId, request), "评论已发表");
    }

    /** 删除自己的评论（物理删除） */
    @DeleteMapping("/comment/{commentId}")
    public BaseResponse<?> deleteComment(@PathVariable("commentId") Long commentId) {
        ThrowsUtils.throwIf(commentId == null || commentId <= 0, ErrorCode.PARAMS_ERROR, "无效的评论ID");
        Long currentUserId = requireCurrentUserId();
        bookCommentService.deleteComment(currentUserId, commentId);
        return ResultUtils.success(null, "评论已删除");
    }
}
