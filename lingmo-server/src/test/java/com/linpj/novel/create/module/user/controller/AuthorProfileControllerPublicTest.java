package com.linpj.novel.create.module.user.controller;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.user.pojo.AuthorPublicVo;
import com.linpj.novel.create.module.user.service.AuthorFollowService;
import com.linpj.novel.create.module.user.service.AuthorInfoService;
import com.linpj.novel.create.module.book.service.BookInfoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** C3 控制器测试：作者公开资料端点委托与非法 ID 拒绝。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthorProfileControllerPublicTest {

    @Mock
    private AuthorInfoService authorInfoService;
    @Mock
    private BookInfoService bookInfoService;

    private AuthorProfileController controller;

    @BeforeEach
    void setUp() {
        controller = new AuthorProfileController(authorInfoService, bookInfoService,
                org.mockito.Mockito.mock(AuthorFollowService.class));
    }

    @Test
    void 公开资料委托书籍服务查询() {
        AuthorPublicVo vo = new AuthorPublicVo();
        vo.setAuthorId(5L);
        when(bookInfoService.getAuthorPublicProfile(5L)).thenReturn(vo);

        controller.getPublicProfile(5L);

        verify(bookInfoService).getAuthorPublicProfile(5L);
    }

    @Test
    void 非法作者ID被拒且不触达服务层() {
        assertThrows(BusinessException.class, () -> controller.getPublicProfile(0L));
        verify(bookInfoService, never()).getAuthorPublicProfile(anyLong());
    }
}
