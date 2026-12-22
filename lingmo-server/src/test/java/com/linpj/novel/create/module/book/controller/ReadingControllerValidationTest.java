package com.linpj.novel.create.module.book.controller;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.dto.BookCreateRequest;
import com.linpj.novel.create.module.book.dto.BookInfoUpdateRequest;
import com.linpj.novel.create.module.book.service.BookCategoryService;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookContentService;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.common.utils.JwtUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.linpj.novel.create.module.book.entity.BookInfo;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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

    /* ---------------- B1：封面上传 ---------------- */

    private static MultipartFile coverFile() {
        return new MockMultipartFile("file", "cover.png", "image/png", new byte[16]);
    }

    @Test
    void uploadCoverVerifiesOwnershipBeforeService() {
        when(ownership.requireOwnedBook(1L))
                .thenThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容"));

        assertThrows(BusinessException.class, () -> controller.uploadCover(1L, coverFile()));
        verify(ownership).requireOwnedBook(1L);
        verify(books, never()).uploadBookCover(any(), any());
    }

    @Test
    void uploadCoverDelegatesAfterOwnershipPasses() {
        MultipartFile file = coverFile();
        when(books.uploadBookCover(1L, file)).thenReturn("http://minio/bucket/cover.png");

        controller.uploadCover(1L, file);

        verify(ownership).requireOwnedBook(1L);
        verify(books).uploadBookCover(1L, file);
    }

    @Test
    void uploadCoverRejectsInvalidIdBeforeOwnershipCheck() {
        assertThrows(BusinessException.class, () -> controller.uploadCover(0L, coverFile()));
        verify(ownership, never()).requireOwnedBook(any());
        verify(books, never()).uploadBookCover(any(), any());
    }

    /* ---------------- B4：全书导出 ---------------- */

    @Test
    void exportBookVerifiesOwnershipBeforeService() throws Exception {
        when(ownership.requireOwnedBook(1L))
                .thenThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThrows(BusinessException.class, () -> controller.exportBook(1L, "txt", "published", response));
        verify(books, never()).exportBook(any(), any(), any(), any());
    }

    @Test
    void exportBookDelegatesAndSetsAttachmentHeaders() throws Exception {
        BookInfo book = new BookInfo();
        book.setId(1L);
        book.setBookName("雾港夜行");
        when(ownership.requireOwnedBook(1L)).thenReturn(book);
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller.exportBook(1L, "md", "draft", response);

        verify(books).exportBook(eq(1L), eq("md"), eq("draft"), any());
        org.junit.jupiter.api.Assertions.assertTrue(
                response.getHeader("Content-Disposition").contains("attachment"), response.getHeader("Content-Disposition"));
        org.junit.jupiter.api.Assertions.assertTrue(
                response.getContentType().contains("text/markdown"), response.getContentType());
    }

    @Test
    void exportBookRejectsInvalidIdBeforeOwnershipCheck() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThrows(BusinessException.class, () -> controller.exportBook(0L, "txt", "published", response));
        verify(ownership, never()).requireOwnedBook(any());
        verify(books, never()).exportBook(any(), any(), any(), any());
    }

    /* ---------------- C1：书目搜索 ---------------- */

    @Test
    void searchBooksDelegatesToService() {
        when(books.searchBooks("雾港", 1L, 24L, "LATEST")).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 24));

        controller.searchBooks("雾港", 1L, 24L, "LATEST");

        verify(books).searchBooks("雾港", 1L, 24L, "LATEST");
    }
}
