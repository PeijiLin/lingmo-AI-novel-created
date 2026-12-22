package com.linpj.novel.create.module.book.controller;

import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.pojo.BookCommentAddRequest;
import com.linpj.novel.create.module.book.service.BookCommentService;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** C2 控制器测试：所有评论端点只认登录态，userId 不信任请求参数。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BookCommentControllerTest {

    @Mock
    private BookCommentService bookCommentService;

    private BookCommentController controller;

    @BeforeEach
    void setUp() {
        controller = new BookCommentController(bookCommentService);
        UserStatusContext.clear();
    }

    @AfterEach
    void tearDown() {
        UserStatusContext.clear();
    }

    @Test
    void 未登录发表评论被拒且不触达服务层() {
        BookCommentAddRequest request = new BookCommentAddRequest();
        request.setContent("内容");

        BusinessException error = assertThrows(BusinessException.class, () -> controller.addComment(6L, request));

        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), error.getCode());
        verify(bookCommentService, never()).addComment(anyLong(), anyLong(), any());
    }

    @Test
    void 登录发表评论以登录态用户委托服务() {
        UserStatusContext.set("userId", 7L);
        BookCommentAddRequest request = new BookCommentAddRequest();
        request.setContent("内容");
        when(bookCommentService.addComment(eq(7L), eq(6L), eq(request)))
                .thenReturn(new com.linpj.novel.create.module.book.pojo.BookCommentVo());

        controller.addComment(6L, request);

        verify(bookCommentService).addComment(7L, 6L, request);
    }

    @Test
    void 删除评论以登录态用户委托服务() {
        UserStatusContext.set("userId", 7L);

        controller.deleteComment(3L);

        verify(bookCommentService).deleteComment(7L, 3L);
    }

    @Test
    void 列表以登录态用户查询以标注mine() {
        UserStatusContext.set("userId", 7L);
        when(bookCommentService.listComments(eq(6L), any(), eq(1L), eq(20L), eq(7L)))
                .thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 20));

        controller.listComments(6L, null, 1L, 20L, null);

        verify(bookCommentService).listComments(6L, null, 1L, 20L, 7L);
    }

    @Test
    void 游客可读评论列表且当前用户为null() {
        when(bookCommentService.listComments(eq(6L), any(), eq(1L), eq(20L), eq(null)))
                .thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 20));

        controller.listComments(6L, null, 1L, 20L, null);

        verify(bookCommentService).listComments(6L, null, 1L, 20L, null);
    }
}
