package com.linpj.novel.create.controller;

import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.pojo.dto.BookCreateRequest;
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

/** 书名超长应在入口被拒绝，而不是落到数据库报错。 */
class ReadingControllerValidationTest {

    private BookInfoService books;
    private ReadingController controller;

    @BeforeEach
    void setUp() {
        books = mock(BookInfoService.class);
        controller = new ReadingController(mock(BookCategoryService.class), books,
                mock(BookContentService.class), mock(BookChapterService.class), mock(BookOwnershipService.class),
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
}
