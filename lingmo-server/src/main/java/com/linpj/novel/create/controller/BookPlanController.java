package com.linpj.novel.create.controller;

import com.linpj.novel.create.bookcreation.BookPlanService;
import com.linpj.novel.create.constant.BaseResponse;
import com.linpj.novel.create.constant.ResultUtils;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.exception.ThrowsUtils;
import com.linpj.novel.create.pojo.dto.BookPlanRequest;
import com.linpj.novel.create.pojo.vo.BookPlanVo;
import com.linpj.novel.create.service.BookOwnershipService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/books/{bookId}/creation/plans")
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookPlanController {
    private final BookPlanService plans;
    private final BookOwnershipService ownership;

    public BookPlanController(BookPlanService plans, BookOwnershipService ownership) {
        this.plans = plans;
        this.ownership = ownership;
    }

    @PostMapping
    public BaseResponse<BookPlanVo> create(@PathVariable long bookId, @RequestBody BookPlanRequest request) {
        ownership.requireOwnedBook(bookId);
        ThrowsUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR);
        var intent = plans.validateIntent(bookId, request.intent());
        return ResultUtils.success(plans.create(bookId, request.sourcePlanId(), intent));
    }

    @GetMapping("/{planId}")
    public BaseResponse<BookPlanVo> get(@PathVariable long bookId, @PathVariable long planId) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(plans.get(bookId, planId));
    }

    @PutMapping("/{planId}")
    public BaseResponse<BookPlanVo> edit(@PathVariable long bookId, @PathVariable long planId,
                                      @RequestBody BookPlanRequest.Edit request) {
        ownership.requireOwnedBook(bookId);
        ThrowsUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR);
        return ResultUtils.success(plans.edit(bookId, planId, request.expectedVersion(), request.content()));
    }

    @PostMapping("/{planId}/volumes/{volumeKey}/refine")
    public BaseResponse<BookPlanVo> refineVolume(@PathVariable long bookId, @PathVariable long planId,
                                                 @PathVariable java.util.UUID volumeKey) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(plans.refineVolume(bookId, planId, volumeKey));
    }

    @PostMapping("/{planId}/confirm")
    public BaseResponse<BookPlanVo> confirm(@PathVariable long bookId, @PathVariable long planId,
                                         @RequestBody BookPlanRequest.Confirm request) {
        ownership.requireOwnedBook(bookId);
        ThrowsUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR);
        return ResultUtils.success(plans.confirm(bookId, planId, request.expectedVersion()));
    }
}
