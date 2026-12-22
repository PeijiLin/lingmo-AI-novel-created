package com.linpj.novel.create.module.user.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.user.mapper.AuthorFollowMapper;
import com.linpj.novel.create.module.user.mapper.AuthorInfoMapper;
import com.linpj.novel.create.module.user.entity.AuthorFollow;
import com.linpj.novel.create.module.user.entity.AuthorInfo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** T11 作者关注：幂等关注、防自关注、取关与状态计数。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthorFollowServiceTest {

    @Mock
    private AuthorFollowMapper followMapper;
    @Mock
    private AuthorInfoMapper authorInfoMapper;

    private AuthorFollowService service;

    @BeforeEach
    void setUp() {
        service = new AuthorFollowService(followMapper, authorInfoMapper);
    }

    private AuthorInfo author(long id, long userId) {
        AuthorInfo info = new AuthorInfo();
        info.setId(id);
        info.setUserId(userId);
        return info;
    }

    @Test
    void 关注新作者时落库并返回已关注状态() {
        when(authorInfoMapper.selectById(5L)).thenReturn(author(5L, 99L));
        AuthorFollow inserted = new AuthorFollow();
        inserted.setFollowerUserId(7L);
        inserted.setAuthorId(5L);
        // 第一次查（关注前）无行；落库后状态查询应查到行
        when(followMapper.selectOne(any(Wrapper.class))).thenReturn(null, inserted);
        when(followMapper.insert(any(AuthorFollow.class))).thenReturn(1);
        when(followMapper.selectCount(any(Wrapper.class))).thenReturn(4L);

        var status = service.follow(7L, 5L);

        assertTrue(status.isFollowing());
        assertEquals(4L, status.getFollowerCount());
        verify(followMapper, times(1)).insert(any(AuthorFollow.class));
    }

    @Test
    void 重复关注幂等不重复落库() {
        when(authorInfoMapper.selectById(5L)).thenReturn(author(5L, 99L));
        AuthorFollow existing = new AuthorFollow();
        existing.setFollowerUserId(7L);
        existing.setAuthorId(5L);
        when(followMapper.selectOne(any(Wrapper.class))).thenReturn(existing);
        when(followMapper.selectCount(any(Wrapper.class))).thenReturn(4L);

        var status = service.follow(7L, 5L);

        assertTrue(status.isFollowing());
        verify(followMapper, never()).insert(any(AuthorFollow.class));
    }

    @Test
    void 不能关注自己() {
        when(authorInfoMapper.selectById(5L)).thenReturn(author(5L, 7L));

        assertThrows(BusinessException.class, () -> service.follow(7L, 5L));
        verify(followMapper, never()).insert(any(AuthorFollow.class));
    }

    @Test
    void 取关幂等并返回未关注状态() {
        when(authorInfoMapper.selectById(5L)).thenReturn(author(5L, 99L));
        when(followMapper.delete(any(Wrapper.class))).thenReturn(1);
        when(followMapper.selectCount(any(Wrapper.class))).thenReturn(3L);

        var status = service.unfollow(7L, 5L);

        assertFalse(status.isFollowing());
        assertEquals(3L, status.getFollowerCount());
        verify(followMapper, times(1)).delete(any(Wrapper.class));
    }

    @Test
    void 并发关注撞唯一键时幂等返回已关注() {
        when(authorInfoMapper.selectById(5L)).thenReturn(author(5L, 99L));
        AuthorFollow raced = new AuthorFollow();
        raced.setFollowerUserId(7L);
        raced.setAuthorId(5L);
        // 先查无 → 并发另一请求先落库 → 本次 insert 撞键 → 状态查询查到行
        when(followMapper.selectOne(any(Wrapper.class))).thenReturn(null, raced);
        when(followMapper.insert(any(AuthorFollow.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("dup"));
        when(followMapper.selectCount(any(Wrapper.class))).thenReturn(4L);

        var status = service.follow(7L, 5L);

        assertTrue(status.isFollowing());
        assertEquals(4L, status.getFollowerCount());
    }

    @Test
    void 作者不存在时关注被拒() {
        when(authorInfoMapper.selectById(404L)).thenReturn(null);

        assertThrows(BusinessException.class, () -> service.follow(7L, 404L));
    }
}
