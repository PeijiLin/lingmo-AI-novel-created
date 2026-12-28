package com.linpj.novel.create.module.user.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.module.user.pojo.AuthorInfoUpdateRequest;
import com.linpj.novel.create.module.user.pojo.AuthorFollowStatusVo;
import com.linpj.novel.create.module.user.pojo.AuthorProfileVo;
import com.linpj.novel.create.module.user.pojo.AuthorPublicVo;
import com.linpj.novel.create.module.user.service.AuthorFollowService;
import com.linpj.novel.create.module.user.service.AuthorInfoService;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.common.utils.CommonHandle;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 作者档案（个人主页-创作身份）
 * @author HL
 */
@RestController
@RequestMapping("/author")
public class AuthorProfileController {

    /** 作者信息服务 */
    private final AuthorInfoService authorInfoService;
    /** 书籍信息服务 */
    private final BookInfoService bookInfoService;
    /** 作者Follow服务 */
    private final AuthorFollowService authorFollowService;

    public AuthorProfileController(AuthorInfoService authorInfoService, BookInfoService bookInfoService,
                                   AuthorFollowService authorFollowService) {
        this.authorInfoService = authorInfoService;
        this.bookInfoService = bookInfoService;
        this.authorFollowService = authorFollowService;
    }

    /** 确保当前用户ID */
    private Long requireCurrentUserId() {
        Long userId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        return userId;
    }

    /**
     * 当前登录用户的作者档案
     * @return 作者档案；尚未开档时 data 为 null
     */
    @GetMapping("/me")
    public BaseResponse<AuthorProfileVo> getMyAuthorProfile() {
        return ResultUtils.success(authorInfoService.getMyAuthorProfile());
    }

    /**
     * 作者公开主页（C3，公开读）：笔名/方向 + 已发布作品；未发布作品不出现
     */
    @GetMapping("/{authorId}/public")
    public BaseResponse<AuthorPublicVo> getPublicProfile(@PathVariable("authorId") Long authorId) {
        ThrowsUtils.throwIf(authorId == null || authorId <= 0, ErrorCode.PARAMS_ERROR, "无效的作者ID");
        return ResultUtils.success(bookInfoService.getAuthorPublicProfile(authorId));
    }

    /** 关注作者（T11）：幂等，重复关注返回当前状态。 */
    @PostMapping("/{authorId}/follow")
    public BaseResponse<AuthorFollowStatusVo> follow(@PathVariable("authorId") Long authorId) {
        ThrowsUtils.throwIf(authorId == null || authorId <= 0, ErrorCode.PARAMS_ERROR, "无效的作者ID");
        return ResultUtils.success(authorFollowService.follow(requireCurrentUserId(), authorId));
    }

    /** 取关作者（T11）：幂等。 */
    @DeleteMapping("/{authorId}/follow")
    public BaseResponse<AuthorFollowStatusVo> unfollow(@PathVariable("authorId") Long authorId) {
        ThrowsUtils.throwIf(authorId == null || authorId <= 0, ErrorCode.PARAMS_ERROR, "无效的作者ID");
        return ResultUtils.success(authorFollowService.unfollow(requireCurrentUserId(), authorId));
    }

    /** 关注状态（T11）：当前用户是否已关注 + 粉丝总数。 */
    @GetMapping("/{authorId}/follow-status")
    public BaseResponse<AuthorFollowStatusVo> followStatus(@PathVariable("authorId") Long authorId) {
        ThrowsUtils.throwIf(authorId == null || authorId <= 0, ErrorCode.PARAMS_ERROR, "无效的作者ID");
        return ResultUtils.success(authorFollowService.statusOf(requireCurrentUserId(), authorId));
    }

    /**
     * 更新（或首次创建）作者档案
     * @param request 笔名必填，其余字段可空
     * @return 保存后的档案
     */
    @PutMapping("/update")
    public BaseResponse<AuthorProfileVo> updateMyAuthorProfile(@RequestBody AuthorInfoUpdateRequest request) {
        ThrowsUtils.throwIf(CommonHandle.isNull(request), ErrorCode.PARAMS_ERROR);
        return ResultUtils.success(authorInfoService.updateMyAuthorProfile(request));
    }
}
