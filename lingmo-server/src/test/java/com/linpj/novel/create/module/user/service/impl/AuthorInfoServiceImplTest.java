package com.linpj.novel.create.module.user.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.user.dto.AuthorInfoUpdateRequest;
import com.linpj.novel.create.module.user.entity.AuthorInfo;
import com.linpj.novel.create.module.user.entity.UserInfo;
import com.linpj.novel.create.module.user.service.UserInfoService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthorInfoServiceImplTest {

    @Mock
    private UserInfoService userInfoService;

    private AuthorInfoServiceImpl service;

    @BeforeAll
    static void initEntityMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                AuthorInfo.class);
    }

    @BeforeEach
    void setUp() {
        service = spy(new AuthorInfoServiceImpl(userInfoService));
    }

    @Test
    void 新建作者档案时生成邀请码() {
        UserInfo user = new UserInfo();
        user.setId(6L);
        user.setUsername("123");

        doReturn(null).when(service).getOne(any(Wrapper.class));
        when(userInfoService.getById(6L)).thenReturn(user);
        doReturn(true).when(service).save(any(AuthorInfo.class));

        AuthorInfo created = service.resolveByUserId(6L, true);

        assertNotNull(created.getInviteCode());
        assertEquals(16, created.getInviteCode().length());
        assertTrue(created.getInviteCode().matches("[0-9a-f]{16}"));
        assertEquals("123", created.getPenName());
        ArgumentCaptor<AuthorInfo> captor = ArgumentCaptor.forClass(AuthorInfo.class);
        verify(service).save(captor.capture());
        assertNotNull(captor.getValue().getInviteCode());
    }

    @Test
    void 用户名超过20字时自动笔名截断() {
        UserInfo user = new UserInfo();
        user.setId(7L);
        user.setUsername("这是一个非常非常非常长的用户名超过二十个字符限制");

        doReturn(null).when(service).getOne(any(Wrapper.class));
        when(userInfoService.getById(7L)).thenReturn(user);
        doReturn(true).when(service).save(any(AuthorInfo.class));

        AuthorInfo created = service.resolveByUserId(7L, true);

        assertEquals(20, created.getPenName().length());
    }

    @Test
    void 已有作者档案时保留原邀请码且不重复插入() {
        AuthorInfo existing = new AuthorInfo();
        existing.setId(3L);
        existing.setInviteCode("OLD-CODE");

        doReturn(existing).when(service).getOne(any(Wrapper.class));

        AuthorInfo result = service.resolveByUserId(6L, false);

        assertSame(existing, result);
        verify(service, never()).save(any(AuthorInfo.class));
    }

    @org.junit.jupiter.api.AfterEach
    void clearContext() {
        UserStatusContext.clear();
    }

    @Test
    void 更新作者档案拒绝非法邮箱() {
        UserStatusContext.set("userId", 6L);
        AuthorInfoUpdateRequest request = new AuthorInfoUpdateRequest();
        request.setPenName("笔名");
        request.setEmail("not-an-email");

        assertThrows(BusinessException.class, () -> service.updateMyAuthorProfile(request));
        verify(service, never()).updateById(any(AuthorInfo.class));
        verify(service, never()).save(any(AuthorInfo.class));
    }
}
