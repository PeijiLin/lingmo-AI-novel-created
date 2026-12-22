package com.linpj.novel.create.module.book.controller;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.pojo.ChapterReorderRequest;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.book.service.CreateBookService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A4 控制器测试：归属校验先于存储层（与 A2/A3 同款红线）。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CreationBookControllerTest {

    @Mock
    private CreateBookService createBookService;
    @Mock
    private BookInfoService bookInfoService;
    @Mock
    private BookOwnershipService ownership;
    @Mock
    private BookChapterService bookChapterService;

    private CreationBookController controller;

    @BeforeEach
    void setUp() {
        controller = new CreationBookController(createBookService, bookInfoService, ownership, bookChapterService);
    }

    @Test
    void 删除他人章节在归属层即被拒绝且不触达存储层() {
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR))
                .when(ownership).requireOwnedChapter(9L);

        BusinessException error = assertThrows(BusinessException.class, () -> controller.deleteChapter(9L));

        assertEquals(40300, error.getCode());
        verify(createBookService, never()).deleteChapter(any());
    }

    @Test
    void 删除自己章节先校验归属再委托服务() {
        CreateBook persisted = new CreateBook();
        persisted.setId(9L);
        when(ownership.requireOwnedChapter(9L)).thenReturn(persisted);

        controller.deleteChapter(9L);

        verify(createBookService).deleteChapter(persisted);
    }

    @Test
    void 重排他人书籍在归属层即被拒绝且不触达存储层() {
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR))
                .when(ownership).requireOwnedBook(6L);

        BusinessException error = assertThrows(BusinessException.class,
                () -> controller.reorderChapters(new ChapterReorderRequest(6L, List.of(1L, 2L))));

        assertEquals(40300, error.getCode());
        verify(createBookService, never()).reorderChapters(any(), any());
    }

    @Test
    void 重排自己书籍先校验归属再委托服务() {
        when(createBookService.reorderChapters(eq(6L), eq(List.of(2L, 1L)))).thenReturn(List.of());

        controller.reorderChapters(new ChapterReorderRequest(6L, List.of(2L, 1L)));

        verify(createBookService).reorderChapters(6L, List.of(2L, 1L));
    }

    /* ---------------- 详情页作者标记（导出/创作入口的前端可见性依据） ---------------- */

    @Test
    void 作者本人带令牌查询详情时VO带owned标记() {
        com.linpj.novel.create.module.book.pojo.BookInfoListVo vo = new com.linpj.novel.create.module.book.pojo.BookInfoListVo();
        vo.setId(6L);
        when(bookInfoService.queryBookInfoById(6L)).thenReturn(vo);
        when(bookChapterService.listReadable(6L))
                .thenReturn(List.of(new com.linpj.novel.create.module.book.pojo.BookChapter()));
        // 公开读端点不设线程上下文：作者身份必须从 Bearer 解析
        com.linpj.novel.create.common.utils.JwtUtils jwtUtils = org.mockito.Mockito.mock(com.linpj.novel.create.common.utils.JwtUtils.class);
        when(jwtUtils.getOptionalUserId("Bearer token")).thenReturn(26L);
        controller.setJwtUtils(jwtUtils);
        when(ownership.isOwnedBook(6L, 26L)).thenReturn(true);
        org.springframework.mock.web.MockHttpServletRequest request = new org.springframework.mock.web.MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer token");

        com.linpj.novel.create.module.book.pojo.BookInfoListVo result = controller.queryBookInfoById(6L, request).getData();

        assertEquals(Boolean.TRUE, result.getOwned());
    }

    @Test
    void 非作者或游客查询已发布详情时owned为false() {
        com.linpj.novel.create.module.book.pojo.BookInfoListVo vo = new com.linpj.novel.create.module.book.pojo.BookInfoListVo();
        vo.setId(6L);
        when(bookInfoService.queryBookInfoById(6L)).thenReturn(vo);
        when(bookChapterService.listReadable(6L))
                .thenReturn(List.of(new com.linpj.novel.create.module.book.pojo.BookChapter()));
        when(ownership.isOwnedBook(org.mockito.ArgumentMatchers.eq(6L), org.mockito.ArgumentMatchers.any()))
                .thenReturn(false);

        com.linpj.novel.create.module.book.pojo.BookInfoListVo result = controller.queryBookInfoById(6L,
                org.mockito.Mockito.mock(jakarta.servlet.http.HttpServletRequest.class)).getData();

        assertEquals(Boolean.FALSE, result.getOwned());
    }

    @Test
    void 重排空请求被拒() {
        assertThrows(BusinessException.class, () -> controller.reorderChapters(null));
        assertThrows(BusinessException.class,
                () -> controller.reorderChapters(new ChapterReorderRequest(6L, List.of())));
        verify(createBookService, never()).reorderChapters(any(), any());
    }
}
