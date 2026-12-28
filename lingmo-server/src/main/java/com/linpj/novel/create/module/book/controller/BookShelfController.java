package com.linpj.novel.create.module.book.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.book.pojo.BookShelfAddRequest;
import com.linpj.novel.create.module.book.pojo.BookInfoListVo;
import com.linpj.novel.create.module.book.service.UserBookshelfService;
import com.linpj.novel.create.common.utils.CommonHandle;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * @author HL
 */
@RestController
@RequestMapping("/bookshelf")
public class BookShelfController {

    /** 用户Bookshelf服务 */
    private final UserBookshelfService userBookshelfService;

    public BookShelfController(UserBookshelfService userBookshelfService) {
        this.userBookshelfService = userBookshelfService;
    }


    /**
     * 添加书架图书
     * @param bookShelfAddRequest
     * @return
     */
    @PostMapping("/add")
    public BaseResponse<Long> addBook(@RequestBody BookShelfAddRequest bookShelfAddRequest) {
        ThrowsUtils.throwIf(CommonHandle.isNull(bookShelfAddRequest), ErrorCode.PARAMS_ERROR);
        return ResultUtils.success(userBookshelfService.addBook(bookShelfAddRequest));
    }

    /**
     * 我的书架（需登录）：按最近加入优先分页返回书目。
     * userId 只取当前登录态，不信任前端传参。
     */
    @GetMapping("/list")
    public BaseResponse<Page<BookInfoListVo>> listShelf(
            @RequestParam(value = "pageNum", defaultValue = "1") long pageNum,
            @RequestParam(value = "pageSize", defaultValue = "24") long pageSize) {
        Long userId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        return ResultUtils.success(userBookshelfService.listShelfBooks(userId, pageNum, pageSize));
    }

    /**
     * 移出书架（A5）：userId 只取当前登录态，只删本人该行；不在架时幂等成功（前端据此刷新列表）。
     */
    @DeleteMapping("/{bookId}")
    public BaseResponse<?> removeBook(@PathVariable("bookId") Long bookId) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "书籍ID不合法");
        Long userId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        userBookshelfService.removeFromShelf(userId, bookId);
        return ResultUtils.success(null, "已移出书架");
    }

}
