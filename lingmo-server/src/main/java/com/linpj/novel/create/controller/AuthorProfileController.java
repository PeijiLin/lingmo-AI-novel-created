package com.linpj.novel.create.controller;

import com.linpj.novel.create.constant.BaseResponse;
import com.linpj.novel.create.constant.ResultUtils;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.exception.ThrowsUtils;
import com.linpj.novel.create.pojo.dto.AuthorInfoUpdateRequest;
import com.linpj.novel.create.pojo.vo.AuthorProfileVo;
import com.linpj.novel.create.pojo.vo.AuthorPublicVo;
import com.linpj.novel.create.service.AuthorInfoService;
import com.linpj.novel.create.service.BookInfoService;
import com.linpj.novel.create.utils.CommonHandle;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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

    private final AuthorInfoService authorInfoService;
    private final BookInfoService bookInfoService;

    public AuthorProfileController(AuthorInfoService authorInfoService, BookInfoService bookInfoService) {
        this.authorInfoService = authorInfoService;
        this.bookInfoService = bookInfoService;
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
