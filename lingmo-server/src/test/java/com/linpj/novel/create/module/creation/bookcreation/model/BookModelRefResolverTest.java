package com.linpj.novel.create.module.creation.bookcreation.model;

import com.linpj.novel.create.module.user.mapper.AuthorInfoMapper;
import com.linpj.novel.create.module.book.mapper.BookInfoMapper;
import com.linpj.novel.create.module.user.entity.AuthorInfo;
import com.linpj.novel.create.module.book.entity.BookInfo;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import com.linpj.novel.create.module.user.service.UserModelConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BookModelRefResolverTest {

    private BookInfoMapper books;
    private AuthorInfoMapper authors;
    private UserModelConfigService configs;
    private BookModelRefResolver resolver;

    @BeforeEach
    void setUp() {
        books = mock(BookInfoMapper.class);
        authors = mock(AuthorInfoMapper.class);
        configs = mock(UserModelConfigService.class);
        resolver = new BookModelRefResolver(configs, books, authors);
    }

    private void stubAuthorChain(long bookId, long authorId, long userId) {
        var book = new BookInfo();
        book.setId(bookId);
        book.setAuthorId(authorId);
        var author = new AuthorInfo();
        author.setId(authorId);
        author.setUserId(userId);
        when(books.selectById(bookId)).thenReturn(book);
        when(authors.selectById(authorId)).thenReturn(author);
    }

    @Test
    void resolvesThroughBookAuthorChain() {
        stubAuthorChain(3L, 8L, 21L);
        var expected = new ModelRef(21L, CreationMode.PRECISE, 5L, 2, "user-model-x");
        when(configs.snapshot(21L, CreationMode.PRECISE)).thenReturn(expected);

        assertEquals(expected, resolver.resolveForBook(3L, CreationMode.PRECISE));
    }

    @Test
    void chapterTierResolvesByItsOwnModeNotRunMode() {
        stubAuthorChain(3L, 8L, 21L);
        when(configs.snapshot(21L, CreationMode.PRECISE))
                .thenReturn(new ModelRef(21L, CreationMode.PRECISE, 5L, 2, "m"));
        when(configs.snapshot(21L, CreationMode.STANDARD))
                .thenReturn(new ModelRef(21L, CreationMode.STANDARD, 4L, 1, "m2"));

        assertEquals(CreationMode.PRECISE, resolver.resolveForBook(3L, CreationMode.PRECISE).mode());
    }

    @Test
    void orphanBookFallsBackToPlatformInsteadOfFailing() {
        when(books.selectById(99L)).thenReturn(null);
        var ref = resolver.resolveForBook(99L, CreationMode.STANDARD);
        assertTrue(ref.isPlatform());
        assertNull(ref.userId());
    }

    @Test
    void authorLookupFailureFallsBackToPlatformInsteadOfThrowing() {
        when(books.selectById(3L)).thenThrow(new RuntimeException("db down"));
        var ref = resolver.resolveForBook(3L, CreationMode.PRECISE);
        assertTrue(ref.isPlatform());
        assertEquals(CreationMode.PRECISE, ref.mode());
    }

    @Test
    void nullBookOrModeStaysSafe() {
        var ref = resolver.resolveForBook(null, null);
        assertTrue(ref.isPlatform());
        assertEquals(CreationMode.STANDARD, ref.mode());
    }
}
