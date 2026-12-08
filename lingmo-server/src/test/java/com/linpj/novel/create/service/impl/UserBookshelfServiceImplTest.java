package com.linpj.novel.create.service.impl;

import com.baomidou.mybatisplus.extension.conditions.query.LambdaQueryChainWrapper;
import com.linpj.novel.create.context.UserStatusContext;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.pojo.dto.BookShelfAddRequest;
import com.linpj.novel.create.pojo.entity.BookInfo;
import com.linpj.novel.create.pojo.entity.UserBookshelf;
import com.linpj.novel.create.pojo.entity.UserInfo;
import com.linpj.novel.create.service.BookInfoService;
import com.linpj.novel.create.service.UserInfoService;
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
}
