package com.linpj.novel.create.module.creation.controller;

import com.linpj.novel.create.module.creation.bookcreation.plan.BookPlanService;
import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.creation.pojo.BookPlanRequest;
import com.linpj.novel.create.module.creation.pojo.BookPlanVo;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 书籍计划控制器 */
@RestController
@RequestMapping("/books/{bookId}/creation/plans")
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookPlanController {
    /** 计划 */
    private final BookPlanService plans;
    /** 所有权 */
    private final BookOwnershipService ownership;

    public BookPlanController(BookPlanService plans, BookOwnershipService ownership) {
        this.plans = plans;
        this.ownership = ownership;
    }

    /** 创建 */
    @PostMapping
    public BaseResponse<BookPlanVo> create(@PathVariable long bookId, @RequestBody BookPlanRequest request) {
        ownership.requireOwnedBook(bookId);
        ThrowsUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR);
        var intent = plans.validateIntent(bookId, request.intent());
        return ResultUtils.success(plans.create(bookId, request.sourcePlanId(), intent));
    }

    /** 获取 */
    @GetMapping("/{planId}")
    public BaseResponse<BookPlanVo> get(@PathVariable long bookId, @PathVariable long planId) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(plans.get(bookId, planId));
    }

    /** 规划历史：前端恢复/版本切换用（不依赖 localStorage）。 */
    @GetMapping
    public BaseResponse<java.util.List<com.linpj.novel.create.module.creation.mapper.BookPlanMapper.Summary>> list(
            @PathVariable long bookId, @RequestParam(defaultValue = "20") int limit) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(plans.list(bookId, limit));
    }

    /** edit */
    @PutMapping("/{planId}")
    public BaseResponse<BookPlanVo> edit(@PathVariable long bookId, @PathVariable long planId,
                                      @RequestBody BookPlanRequest.Edit request) {
        ownership.requireOwnedBook(bookId);
        ThrowsUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR);
        return ResultUtils.success(plans.edit(bookId, planId, request.expectedVersion(), request.content()));
    }

    /** 精修卷 */
    @PostMapping("/{planId}/volumes/{volumeKey}/refine")
    public BaseResponse<BookPlanVo> refineVolume(@PathVariable long bookId, @PathVariable long planId,
                                                 @PathVariable java.util.UUID volumeKey) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(plans.refineVolume(bookId, planId, volumeKey));
    }

    /** 扩展规划：保留确认版已有章卡，只生成新增章段（异步，返回 GENERATING 新规划）。 */
    @PostMapping("/{planId}/extend")
    public BaseResponse<BookPlanVo> extend(@PathVariable long bookId, @PathVariable long planId,
                                           @RequestBody BookPlanRequest.Extend request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(plans.extend(bookId, planId, request));
    }

    /** 确认 */
    @PostMapping("/{planId}/confirm")
    public BaseResponse<BookPlanVo> confirm(@PathVariable long bookId, @PathVariable long planId,
                                         @RequestBody BookPlanRequest.Confirm request) {
        ownership.requireOwnedBook(bookId);
        ThrowsUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR);
        return ResultUtils.success(plans.confirm(bookId, planId, request.expectedVersion()));
    }
}
