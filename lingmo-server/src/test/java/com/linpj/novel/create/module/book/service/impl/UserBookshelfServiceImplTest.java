package com.linpj.novel.create.module.book.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.conditions.query.LambdaQueryChainWrapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.dto.BookShelfAddRequest;
import com.linpj.novel.create.module.book.entity.BookInfo;
import com.linpj.novel.create.module.book.entity.UserBookshelf;
import com.linpj.novel.create.module.user.entity.UserInfo;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.user.service.UserInfoService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** BUG-10 回归：加入书架只能记到登录用户头上，请求体 userId 一律不可信。 */
class UserBookshelfServiceImplTest {

    private UserBookshelfServiceImpl service;

    @BeforeAll
    static void initEntityMetadata() {
        // 无 Spring/MyBatis 环境时给实体注册 lambda 列缓存，否则 wrapper 条件静默落空（同 BUG-15 回归写法）
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                UserBookshelf.class);
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        BookInfoService bookInfoService = mock(BookInfoService.class);
        UserInfoService userInfoService = mock(UserInfoService.class);
        service = spy(new UserBookshelfServiceImpl(bookInfoService, userInfoService));
        when(bookInfoService.getById(11L)).thenReturn(new BookInfo());
        when(userInfoService.getById(6L)).thenReturn(new UserInfo());
        LambdaQueryChainWrapper<UserBookshelf> chain = mock(LambdaQueryChainWrapper.class);
        when(chain.eq(any(), any())).thenReturn(chain);
        when(chain.one()).thenReturn(null);
        doReturn(chain).when(service).lambdaQuery();
        doReturn(true).when(service).save(any(UserBookshelf.class));
    }

    @AfterEach
    void tearDown() {
        UserStatusContext.clear();
    }

    @Test
    void payloadUserIdCannotShelfIntoAnotherUsersAccount() {
        UserStatusContext.set("userId", 6L);
        BookShelfAddRequest req = new BookShelfAddRequest();
        req.setBookId(11L);
        req.setUserId(7L);

        service.addBook(req);

        ArgumentCaptor<UserBookshelf> captor = ArgumentCaptor.forClass(UserBookshelf.class);
        verify(service).save(captor.capture());
        assertEquals(6L, captor.getValue().getUserId());
    }

    @Test
    void notLoggedInRejectedEvenIfPayloadCarriesUserId() {
        UserStatusContext.clear();
        BookShelfAddRequest req = new BookShelfAddRequest();
        req.setBookId(11L);
        req.setUserId(6L);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.addBook(req));
        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), ex.getCode());
        verify(service, never()).save(any(UserBookshelf.class));
    }

    /* ---------------- A5 书架移除 ---------------- */

    @Test
    void removeFromShelf只删除当前用户自己的书架行() {
        doReturn(true).when(service).remove(any(Wrapper.class));

        boolean removed = service.removeFromShelf(6L, 11L);

        org.junit.jupiter.api.Assertions.assertTrue(removed);
        ArgumentCaptor<Wrapper<UserBookshelf>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(service).remove(captor.capture());
        @SuppressWarnings("unchecked")
        LambdaQueryWrapper<UserBookshelf> wrapper = (LambdaQueryWrapper<UserBookshelf>) captor.getValue();
        java.util.Collection<Object> params = wrapper.getParamNameValuePairs().values();
        org.junit.jupiter.api.Assertions.assertTrue(wrapper.getSqlSegment().contains("user_id")
                && params.stream().anyMatch(v -> "6".equals(String.valueOf(v))),
                "删除条件必须限定当前用户，实际参数=" + wrapper.getParamNameValuePairs() + " sql=" + wrapper.getSqlSegment());
        org.junit.jupiter.api.Assertions.assertTrue(params.stream().anyMatch(v -> "11".equals(String.valueOf(v))),
                "删除条件必须限定目标书籍");
    }

    @Test
    void removeFromShelf拒绝未登录与非法书籍ID() {
        assertThrows(BusinessException.class, () -> service.removeFromShelf(null, 11L));
        assertThrows(BusinessException.class, () -> service.removeFromShelf(0L, 11L));
        assertThrows(BusinessException.class, () -> service.removeFromShelf(6L, 0L));
        verify(service, never()).remove(any(Wrapper.class));
    }

    @Test
    void removeFromShelf未在架时幂等返回false不抛错() {
        doReturn(false).when(service).remove(any(Wrapper.class));

        org.junit.jupiter.api.Assertions.assertFalse(service.removeFromShelf(6L, 99L));
    }
}
