package com.linpj.novel.create.module.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.user.mapper.AuthorFollowMapper;
import com.linpj.novel.create.module.user.mapper.AuthorInfoMapper;
import com.linpj.novel.create.module.user.pojo.AuthorFollow;
import com.linpj.novel.create.module.user.pojo.AuthorInfo;
import com.linpj.novel.create.module.user.pojo.AuthorFollowStatusVo;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.Date;

/**
 * 作者关注服务（T11）：关注/取关幂等，防自关注，只认登录态当前用户。
 */
@Service
public class AuthorFollowService {

    /** 作者Follow数据访问接口 */
    private final AuthorFollowMapper followMapper;
    /** 作者信息映射器 */
    private final AuthorInfoMapper authorInfoMapper;

    public AuthorFollowService(AuthorFollowMapper followMapper, AuthorInfoMapper authorInfoMapper) {
        this.followMapper = followMapper;
        this.authorInfoMapper = authorInfoMapper;
    }

    /** follow */
    public AuthorFollowStatusVo follow(Long userId, Long authorId) {
        AuthorInfo author = requireAuthor(authorId);
        ThrowsUtils.throwIf(userId != null && userId.equals(author.getUserId()),
                ErrorCode.PARAMS_ERROR, "不能关注自己");
        AuthorFollow existing = find(userId, authorId);
        if (existing == null) {
            AuthorFollow row = new AuthorFollow();
            row.setFollowerUserId(userId);
            row.setAuthorId(authorId);
            row.setCreateTime(new Date());
            try {
                followMapper.insert(row);
            } catch (DuplicateKeyException e) {
                // 终审 Minor：并发双击/多标签页已抢先落库，按幂等返回当前状态
            }
        }
        return statusOf(userId, authorId);
    }

    /** unfollow */
    public AuthorFollowStatusVo unfollow(Long userId, Long authorId) {
        requireAuthor(authorId);
        followMapper.delete(new LambdaQueryWrapper<AuthorFollow>()
                .eq(AuthorFollow::getFollowerUserId, userId)
                .eq(AuthorFollow::getAuthorId, authorId));
        return statusOf(userId, authorId);
    }

    /** 状态 */
    public AuthorFollowStatusVo statusOf(Long userId, Long authorId) {
        AuthorFollowStatusVo vo = new AuthorFollowStatusVo();
        vo.setFollowing(userId != null && find(userId, authorId) != null);
        vo.setFollowerCount(countByAuthor(authorId));
        return vo;
    }

    /** 按作者数量 */
    public long countByAuthor(Long authorId) {
        if (authorId == null) return 0L;
        Long count = followMapper.selectCount(new LambdaQueryWrapper<AuthorFollow>()
                .eq(AuthorFollow::getAuthorId, authorId));
        return count == null ? 0L : count;
    }

    /** 确保作者 */
    private AuthorInfo requireAuthor(Long authorId) {
        ThrowsUtils.throwIf(authorId == null || authorId <= 0, ErrorCode.PARAMS_ERROR, "无效的作者ID");
        AuthorInfo author = authorInfoMapper.selectById(authorId);
        ThrowsUtils.throwIf(author == null, ErrorCode.NOT_FOUND_ERROR, "作者不存在");
        return author;
    }

    /** 查找 */
    private AuthorFollow find(Long userId, Long authorId) {
        if (userId == null || authorId == null) return null;
        return followMapper.selectOne(new LambdaQueryWrapper<AuthorFollow>()
                .eq(AuthorFollow::getFollowerUserId, userId)
                .eq(AuthorFollow::getAuthorId, authorId)
                .last("LIMIT 1"));
    }
}
