package com.linpj.novel.create.module.book.service;

import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.user.mapper.AuthorInfoMapper;
import com.linpj.novel.create.module.book.mapper.BookInfoMapper;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.user.entity.AuthorInfo;
import com.linpj.novel.create.module.book.entity.BookInfo;
import com.linpj.novel.create.module.book.entity.CreateBook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BookOwnershipServiceTest {
    private final BookInfoMapper books = mock(BookInfoMapper.class);
    private final AuthorInfoMapper authors = mock(AuthorInfoMapper.class);
    private final CreateBookMapper chapters = mock(CreateBookMapper.class);
    private final BookOwnershipService service = new BookOwnershipService(books, authors, chapters);

    @BeforeEach void setUp() {
        UserStatusContext.set("userId", 7L);
        BookInfo book = new BookInfo(); book.setId(11L); book.setAuthorId(21L);
        AuthorInfo author = new AuthorInfo(); author.setId(21L); author.setUserId(7L);
        when(books.selectById(11L)).thenReturn(book);
        when(authors.selectById(21L)).thenReturn(author);
        CreateBook chapter = new CreateBook(); chapter.setId(31L); chapter.setBookId(11L);
        when(chapters.selectById(31L)).thenReturn(chapter);
    }
    @AfterEach void clear() { UserStatusContext.clear(); }

    @Test void ownerCanAccessBookAndChapter() {
        assertEquals(11L, service.requireOwnedBook(11L).getId());
        assertEquals(31L, service.requireOwnedChapter(31L).getId());
        assertDoesNotThrow(() -> service.requireChapterInBook(11L, 31L));
    }
    @Test void anotherUserCannotReadPrivateBook() {
        UserStatusContext.set("userId", 8L);
        assertEquals(ErrorCode.FORBIDDEN_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> service.requireOwnedBook(11L)).getCode());
    }
    @Test void anonymousCannotReadPrivateChapter() {
        UserStatusContext.clear();
        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> service.requireOwnedChapter(31L)).getCode());
    }
    @Test void chapterFromDifferentBookIsRejected() {
        assertThrows(BusinessException.class, () -> service.requireChapterInBook(12L, 31L));
    }
    @Test void missingAuthorAndInvalidIdsFailClosed() {
        when(authors.selectById(21L)).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.requireOwnedBook(11L));
        assertThrows(BusinessException.class, () -> service.requireOwnedBook(null));
        assertThrows(BusinessException.class, () -> service.requireOwnedChapter(-1L));
    }
}
