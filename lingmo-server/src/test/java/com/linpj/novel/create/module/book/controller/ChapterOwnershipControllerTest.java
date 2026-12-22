package com.linpj.novel.create.module.book.controller;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.pojo.CreateBookAddRequest;
import com.linpj.novel.create.module.book.pojo.CreateBookPageRequest;
import com.linpj.novel.create.module.book.pojo.CreateBookUpdateRequest;
import com.linpj.novel.create.module.book.pojo.BookChapter;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.book.pojo.BookInfoListVo;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.book.service.CreateBookService;
import com.linpj.novel.create.common.utils.JwtUtils;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class ChapterOwnershipControllerTest {
    private final BookOwnershipService ownership = mock(BookOwnershipService.class);
    private final CreateBookService chapters = mock(CreateBookService.class);
    private final BookInfoService books = mock(BookInfoService.class);
    private final BookChapterService bookChapters = mock(BookChapterService.class);
    private final JwtUtils jwtUtils = mock(JwtUtils.class);
    private final CreationBookController controller = new CreationBookController(chapters, books, ownership, bookChapters);

    @Test
    void foreignChapterCannotBeEditedOrListedAndForeignBookCannotBePublished() {
        when(ownership.requireOwnedChapter(3L)).thenThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR));
        when(ownership.requireOwnedBook(5L)).thenThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR));
        CreateBookPageRequest page = new CreateBookPageRequest();
        page.setBookId(5L);
        ReadingController reading = new ReadingController(null, books, null, null, ownership, jwtUtils);

        assertThrows(BusinessException.class,
                () -> controller.updateCreateBook(new CreateBookUpdateRequest(3L, "正文", null, null, null, 1L)));
        assertThrows(BusinessException.class, () -> controller.createBookPageByBookId(page));
        assertThrows(BusinessException.class, () -> reading.publishBook(
                new com.linpj.novel.create.module.book.pojo.BookPublishRequest(5L, null)));
        verifyNoInteractions(chapters, books);
    }

    @Test
    void updateUsesPersistedBookForChapterSettlement() {
        CreateBook existing = new CreateBook();
        existing.setId(3L);
        existing.setBookId(5L);
        when(ownership.requireOwnedChapter(3L)).thenReturn(existing);

        existing.setContentRevision(2L);
        controller.updateCreateBook(new CreateBookUpdateRequest(3L, "标题", null, 2, "正文", 2L));

        ArgumentCaptor<CreateBook> patch = ArgumentCaptor.forClass(CreateBook.class);
        verify(chapters).updateCreateBook(patch.capture());
        assertEquals(5L, patch.getValue().getBookId());
        assertEquals("正文", patch.getValue().getContent());
        assertEquals(2L, patch.getValue().getContentRevision());
    }

    @Test
    void staleEditorRevisionIsRejectedBeforeWriting() {
        CreateBook existing = new CreateBook();
        existing.setId(3L);
        existing.setBookId(5L);
        existing.setContentRevision(2L);
        when(ownership.requireOwnedChapter(3L)).thenReturn(existing);

        BusinessException conflict = assertThrows(BusinessException.class, () ->
                controller.updateCreateBook(new CreateBookUpdateRequest(3L, "标题", null, 2, "旧稿", 1L)));

        assertEquals(40900, conflict.getCode());
        verifyNoInteractions(chapters);
    }

    @Test
    void contentUpdateWithoutRevisionIsRejected() {
        CreateBook existing = new CreateBook();
        existing.setId(3L);
        existing.setBookId(5L);
        existing.setContentRevision(2L);
        when(ownership.requireOwnedChapter(3L)).thenReturn(existing);

        BusinessException error = assertThrows(BusinessException.class, () ->
                controller.updateCreateBook(new CreateBookUpdateRequest(3L, "标题", null, 2, "正文", null)));

        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), error.getCode());
        verifyNoInteractions(chapters);
    }

    @Test
    void metaOnlyUpdateWithoutRevisionStillAllowed() {
        CreateBook existing = new CreateBook();
        existing.setId(3L);
        existing.setBookId(5L);
        existing.setContentRevision(2L);
        when(ownership.requireOwnedChapter(3L)).thenReturn(existing);

        controller.updateCreateBook(new CreateBookUpdateRequest(3L, "新标题", "新简介", null, null, null));

        verify(chapters).updateCreateBook(any(CreateBook.class));
    }

    @Test
    void readingIncrementParsesBearerUserForDedup() {
        ReadingController reading = new ReadingController(null, books, null, null, ownership, jwtUtils);
        when(jwtUtils.getUserIdFromToken("tok-b")).thenReturn("13");
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn("Bearer tok-b");

        reading.incrementReading(java.util.Map.of("bookId", 15), request);

        verify(books).incrementReadingCount(15L, 13L, request.getRemoteAddr());
    }

    @Test
    void unpublishedBookInfoHiddenFromNonOwner() {
        BookInfoListVo vo = new BookInfoListVo();
        vo.setId(5L);
        when(books.queryBookInfoById(5L)).thenReturn(vo);
        when(bookChapters.listReadable(5L)).thenReturn(java.util.List.of());
        when(ownership.requireOwnedBook(5L)).thenThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR));

        BusinessException ex = assertThrows(BusinessException.class, () -> controller.queryBookInfoById(5L, null));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), ex.getCode());
    }

    @Test
    void publishedBookInfoReadableByNonOwner() {
        BookInfoListVo vo = new BookInfoListVo();
        vo.setId(5L);
        when(books.queryBookInfoById(5L)).thenReturn(vo);
        when(bookChapters.listReadable(5L)).thenReturn(java.util.List.of(new BookChapter()));

        assertEquals(vo, controller.queryBookInfoById(5L, null).getData());
    }

    @Test
    void loggedInNonOwnerUnpublishedStillHidden() {
        com.linpj.novel.create.common.context.UserStatusContext.set("userId", 7L);
        try {
            BookInfoListVo vo = new BookInfoListVo();
            vo.setId(5L);
            when(books.queryBookInfoById(5L)).thenReturn(vo);
            when(bookChapters.listReadable(5L)).thenReturn(java.util.List.of());
            when(ownership.requireOwnedBook(5L, 7L)).thenThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR));

            BusinessException ex = assertThrows(BusinessException.class, () -> controller.queryBookInfoById(5L, null));

            assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), ex.getCode());
        } finally {
            com.linpj.novel.create.common.context.UserStatusContext.clear();
        }
    }

    @Test
    void expiredTokenOnUnpublishedSignalsNotLoginForRefreshReplay() {
        BookInfoListVo vo = new BookInfoListVo();
        vo.setId(5L);
        when(books.queryBookInfoById(5L)).thenReturn(vo);
        when(bookChapters.listReadable(5L)).thenReturn(java.util.List.of());
        controller.setJwtUtils(jwtUtils);
        when(jwtUtils.getOptionalUserId("Bearer expired-token")).thenReturn(null);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn("Bearer expired-token");

        BusinessException ex = assertThrows(BusinessException.class, () -> controller.queryBookInfoById(5L, request));

        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), ex.getCode());
    }

    @Test
    void missingBookInfoIsNotFound() {
        when(books.queryBookInfoById(999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class, () -> controller.queryBookInfoById(999L, null));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), ex.getCode());
    }

    @Test
    void newChapterUsesTheWorksAuthor() {
        CreateBookAddRequest request = new CreateBookAddRequest();
        request.setBookId(5L);
        request.setAuthorId(99L);
        BookInfo owned = new BookInfo();
        owned.setAuthorId(7L);
        when(ownership.requireOwnedBook(5L)).thenReturn(owned);

        controller.addCreateBook(request);

        verify(chapters).addCreateBook(argThat(chapter -> Long.valueOf(7).equals(chapter.getAuthorId())));
    }
}
