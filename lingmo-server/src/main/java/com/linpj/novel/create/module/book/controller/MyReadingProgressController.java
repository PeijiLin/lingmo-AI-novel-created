package com.linpj.novel.create.module.book.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.book.pojo.MyProgressVo;
import com.linpj.novel.create.module.book.service.ReadingSyncService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 「我的继续阅读」列表（T4）：独立控制器避免与 /book/{bookId} 路径变量冲突，
 * 实际路径 /api/book/progress/my（叠加 context-path），只认登录态本人行。
 */
@RestController
@RequestMapping("/book/progress")
public class MyReadingProgressController {

    /** 阅读同步服务 */
    private final ReadingSyncService readingSyncService;

    public MyReadingProgressController(ReadingSyncService readingSyncService) {
        this.readingSyncService = readingSyncService;
    }

    /** 列出My进度 */
    @GetMapping("/my")
    public BaseResponse<List<MyProgressVo>> listMyProgress() {
        Long userId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        return ResultUtils.success(readingSyncService.listMyProgress(userId));
    }
}
