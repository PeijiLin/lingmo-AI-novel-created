package com.linpj.novel.create.module.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.user.mapper.AuthorInfoMapper;
import com.linpj.novel.create.module.user.pojo.AuthorInfoUpdateRequest;
import com.linpj.novel.create.module.user.pojo.AuthorInfo;
import com.linpj.novel.create.module.user.pojo.UserInfo;
import com.linpj.novel.create.module.user.pojo.AuthorProfileVo;
import com.linpj.novel.create.module.user.service.AuthorInfoService;
import com.linpj.novel.create.module.user.service.UserInfoService;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
* @author HL
* @description 针对表【author_info(作者信息)】的数据库操作Service实现
* @createDate 2025-09-14 17:11:42
*/
@Service
public class AuthorInfoServiceImpl extends ServiceImpl<AuthorInfoMapper, AuthorInfo>
    implements AuthorInfoService {

    /** 用户信息服务 */
    private final UserInfoService userInfoService;

    public AuthorInfoServiceImpl(UserInfoService userInfoService) {
        this.userInfoService = userInfoService;
    }

    @Override
    public AuthorInfo resolveByUserId(Long userId, boolean createIfAbsent) {
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.PARAMS_ERROR);
        AuthorInfo authorInfo = this.getOne(
                new LambdaQueryWrapper<AuthorInfo>().eq(AuthorInfo::getUserId, userId));
        if (authorInfo == null && createIfAbsent) {
            UserInfo userInfo = userInfoService.getById(userId);
            authorInfo = new AuthorInfo();
            authorInfo.setUserId(userId);
            authorInfo.setInviteCode(UUID.randomUUID().toString().replace("-", "").substring(0, 16));
            String penName = userInfo != null && StringUtils.isNotBlank(userInfo.getUsername())
                    ? userInfo.getUsername() : "作者" + userId;
            authorInfo.setPenName(StringUtils.substring(penName, 0, 20));
            authorInfo.setStatus(0);
            java.util.Date now = new java.util.Date();
            authorInfo.setCreateTime(now);
            authorInfo.setUpdateTime(now);
            boolean saved = this.save(authorInfo);
            ThrowsUtils.throwIf(!saved, ErrorCode.SYSTEM_ERROR, "作者创建失败");
        }
        return authorInfo;
    }

    @Override
    public AuthorProfileVo getMyAuthorProfile() {
        Long userId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(userId == null, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        AuthorInfo authorInfo = resolveByUserId(userId, false);
        return authorInfo == null ? null : toProfileVo(authorInfo);
    }

    @Override
    public AuthorProfileVo updateMyAuthorProfile(AuthorInfoUpdateRequest request) {
        ThrowsUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR);
        Long userId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(userId == null, ErrorCode.NOT_LOGIN_ERROR, "请先登录");

        // 笔名必填（唯一必填项）
        ThrowsUtils.throwIf(StringUtils.isBlank(request.getPenName()), ErrorCode.PARAMS_ERROR, "笔名不能为空");
        String penName = request.getPenName().trim();
        ThrowsUtils.throwIf(penName.length() < 1 || penName.length() > 20, ErrorCode.PARAMS_ERROR, "笔名长度须为 1-20 字");
        // DEF-15：纯文本字段统一拒绝 <> 标记字符（与书名策略一致）
        com.linpj.novel.create.common.utils.PlainTextGuard.requireNoMarkup(penName, "笔名");
        if (request.getWorkDirection() != null) {
            String direction = request.getWorkDirection().trim();
            ThrowsUtils.throwIf(direction.length() > 20, ErrorCode.PARAMS_ERROR, "创作方向长度不能超过 20 字");
            com.linpj.novel.create.common.utils.PlainTextGuard.requireNoMarkup(direction, "创作方向");
            request.setWorkDirection(direction);
        }
        String email = StringUtils.trimToNull(request.getEmail());
        if (email != null) {
            ThrowsUtils.throwIf(!email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$"),
                    ErrorCode.PARAMS_ERROR, "邮箱格式不正确");
        }

        // upsert：无档案则开档，有档案则覆写可编辑字段
        AuthorInfo authorInfo = resolveByUserId(userId, true);
        authorInfo.setPenName(penName);
        authorInfo.setWorkDirection(request.getWorkDirection());
        authorInfo.setEmail(email);
        authorInfo.setTelPhone(StringUtils.trimToNull(request.getTelPhone()));
        authorInfo.setChatAccount(StringUtils.trimToNull(request.getChatAccount()));
        authorInfo.setUpdateTime(new java.util.Date());
        boolean updated = this.updateById(authorInfo);
        ThrowsUtils.throwIf(!updated, ErrorCode.SYSTEM_ERROR, "作者档案保存失败");
        return toProfileVo(this.getById(authorInfo.getId()));
    }

    /**
     * 实体转作者档案 VO
     */
    private AuthorProfileVo toProfileVo(AuthorInfo authorInfo) {
        AuthorProfileVo vo = new AuthorProfileVo();
        vo.setId(authorInfo.getId());
        vo.setPenName(authorInfo.getPenName());
        vo.setWorkDirection(authorInfo.getWorkDirection());
        vo.setEmail(authorInfo.getEmail());
        vo.setTelPhone(authorInfo.getTelPhone());
        vo.setChatAccount(authorInfo.getChatAccount());
        vo.setInviteCode(authorInfo.getInviteCode());
        vo.setCreateTime(authorInfo.getCreateTime());
        return vo;
    }
}
