package com.linpj.novel.create.module.book.controller;

import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.service.UserBookshelfService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A5 控制器测试：移除只认登录态用户，userId 不信任请求参数。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BookShelfControllerTest {

    @Mock
    private UserBookshelfService userBookshelfService;

    private BookShelfController controller;

    @BeforeEach
    void setUp() {
        controller = new BookShelfController(userBookshelfService);
        UserStatusContext.clear();
    }

    @AfterEach
    void tearDown() {
        UserStatusContext.clear();
    }

    @Test
    void 未登录移除书架被拒且不触达存储层() {
        BusinessException error = assertThrows(BusinessException.class, () -> controller.removeBook(11L));

        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), error.getCode());
        verify(userBookshelfService, never()).removeFromShelf(anyLong(), anyLong());
    }

    @Test
    void 登录用户移除时以登录态用户委托服务() {
        UserStatusContext.set("userId", 6L);
        when(userBookshelfService.removeFromShelf(6L, 11L)).thenReturn(true);

        controller.removeBook(11L);

        verify(userBookshelfService).removeFromShelf(6L, 11L);
    }

    @Test
    void 非法书籍ID被拒() {
        UserStatusContext.set("userId", 6L);

        assertThrows(BusinessException.class, () -> controller.removeBook(0L));
        verify(userBookshelfService, never()).removeFromShelf(anyLong(), anyLong());
    }
}
