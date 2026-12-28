package com.linpj.novel.create.module.book.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.book.pojo.BookCommentAddRequest;
import com.linpj.novel.create.module.book.pojo.BookCommentVo;
import com.linpj.novel.create.module.book.service.BookCommentService;
import com.linpj.novel.create.common.utils.JwtUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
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

    /** 书籍评论服务 */
    private final BookCommentService bookCommentService;

    public BookCommentController(BookCommentService bookCommentService) {
        this.bookCommentService = bookCommentService;
    }

    /** 确保当前用户ID */
    private Long requireCurrentUserId() {
        Long userId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        return userId;
    }

    /** T20：白名单路径的可选登录解析（setter 注入；游客为 null，mine 恒 false） */
    private JwtUtils jwtUtils;

    @Autowired
    public void setJwtUtils(JwtUtils jwtUtils) {
        this.jwtUtils = jwtUtils;
    }

    /** 解析可选用户ID */
    private Long resolveOptionalUserId(HttpServletRequest request) {
        String header = request == null ? null : request.getHeader("Authorization");
        if (jwtUtils != null) {
            Long userId = jwtUtils.getOptionalUserId(header);
            if (userId != null) return userId;
        }
        return UserStatusContext.getCurrentUserId();
    }

    /** 评论列表（整书评论为主，chapterId 非空时只看该章评论；T20 起游客可读列表，发表仍需登录） */
    @GetMapping("/{bookId}/comments")
    public BaseResponse<Page<BookCommentVo>> listComments(
            @PathVariable("bookId") Long bookId,
            @RequestParam(required = false) Long chapterId,
            @RequestParam(defaultValue = "1") Long pageNum,
            @RequestParam(defaultValue = "20") Long pageSize,
            HttpServletRequest request) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的作品ID");
        Long currentUserId = resolveOptionalUserId(request);
        long num = pageNum == null ? 1L : pageNum;
        long size = pageSize == null ? 20L : pageSize;
        return ResultUtils.success(bookCommentService.listComments(bookId, chapterId, num, size, currentUserId));
    }

    /** 发表评论（可带整书评分；重复评分改为更新） */
    @PostMapping("/{bookId}/comment")
    public BaseResponse<BookCommentVo> addComment(@PathVariable("bookId") Long bookId,
                                                  @Valid @RequestBody BookCommentAddRequest request) {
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
