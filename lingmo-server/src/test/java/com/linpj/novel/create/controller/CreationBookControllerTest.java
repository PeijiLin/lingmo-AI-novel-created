package com.linpj.novel.create.controller;

import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.pojo.dto.ChapterReorderRequest;
import com.linpj.novel.create.pojo.entity.CreateBook;
import com.linpj.novel.create.service.BookChapterService;
import com.linpj.novel.create.service.BookInfoService;
import com.linpj.novel.create.service.BookOwnershipService;
import com.linpj.novel.create.service.CreateBookService;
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

    @Test
    void 重排空请求被拒() {
        assertThrows(BusinessException.class, () -> controller.reorderChapters(null));
        assertThrows(BusinessException.class,
                () -> controller.reorderChapters(new ChapterReorderRequest(6L, List.of())));
        verify(createBookService, never()).reorderChapters(any(), any());
    }
}
