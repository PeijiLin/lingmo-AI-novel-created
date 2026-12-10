package com.linpj.novel.create.controller;

import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.pojo.dto.BookCreateRequest;
import com.linpj.novel.create.pojo.dto.BookInfoUpdateRequest;
import com.linpj.novel.create.service.BookCategoryService;
import com.linpj.novel.create.service.BookChapterService;
import com.linpj.novel.create.service.BookContentService;
import com.linpj.novel.create.service.BookInfoService;
import com.linpj.novel.create.service.BookOwnershipService;
import com.linpj.novel.create.utils.JwtUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 书名超长应在入口被拒绝，而不是落到数据库报错。 */
class ReadingControllerValidationTest {

    private BookInfoService books;
    private BookOwnershipService ownership;
    private ReadingController controller;

    @BeforeEach
    void setUp() {
        books = mock(BookInfoService.class);
        ownership = mock(BookOwnershipService.class);
        controller = new ReadingController(mock(BookCategoryService.class), books,
                mock(BookContentService.class), mock(BookChapterService.class), ownership,
                mock(JwtUtils.class));
    }

    @Test
    void rejectsOverlongBookName() {
        BookCreateRequest request = new BookCreateRequest();
        request.setBookName("x".repeat(10_000));

        assertThrows(BusinessException.class, () -> controller.createBook(request));
        verify(books, never()).createBook(any());
    }

    @Test
    void rejectsBlankBookName() {
        BookCreateRequest request = new BookCreateRequest();
        request.setBookName("   ");

        assertThrows(BusinessException.class, () -> controller.createBook(request));
        verify(books, never()).createBook(any());
    }

    /* ---------------- A2：编辑作品 ---------------- */

    private static BookInfoUpdateRequest updateRequest(String bookName) {
        BookInfoUpdateRequest request = new BookInfoUpdateRequest();
        request.setBookId(1L);
        request.setBookName(bookName);
        return request;
    }

    @Test
    void updateBookVerifiesOwnershipBeforeService() {
        when(ownership.requireOwnedBook(1L))
                .thenThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容"));

        assertThrows(BusinessException.class, () -> controller.updateBook(updateRequest("新书名")));
        verify(ownership).requireOwnedBook(1L);
        // 归属不过审就不该触达存储层（越权红线）
        verify(books, never()).updateBookInfo(any());
    }

    @Test
    void updateBookRejectsBlankNameBeforeOwnershipCheck() {
        assertThrows(BusinessException.class, () -> controller.updateBook(updateRequest("  ")));
        verify(ownership, never()).requireOwnedBook(any());
        verify(books, never()).updateBookInfo(any());
    }

    @Test
    void updateBookRejectsNullRequest() {
        assertThrows(BusinessException.class, () -> controller.updateBook(null));
        verify(books, never()).updateBookInfo(any());
    }

    /* ---------------- A3：删除作品 ---------------- */

    @Test
    void deleteBookVerifiesOwnershipBeforeService() {
        when(ownership.requireOwnedBook(1L))
                .thenThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容"));

        assertThrows(BusinessException.class, () -> controller.deleteBook(1L));
        verify(ownership).requireOwnedBook(1L);
        // 归属不过审就不该触达存储层（越权红线）
        verify(books, never()).deleteBook(any());
    }

    @Test
    void deleteBookRejectsInvalidId() {
        assertThrows(BusinessException.class, () -> controller.deleteBook(0L));
        verify(ownership, never()).requireOwnedBook(any());
        verify(books, never()).deleteBook(any());
    }

    @Test
    void deleteBookDelegatesAfterOwnershipPasses() {
        controller.deleteBook(1L);

        verify(ownership).requireOwnedBook(1L);
        verify(books).deleteBook(1L);
    }
}
