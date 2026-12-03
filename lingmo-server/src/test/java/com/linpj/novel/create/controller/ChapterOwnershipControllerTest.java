package com.linpj.novel.create.controller;

import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.pojo.dto.CreateBookAddRequest;
import com.linpj.novel.create.pojo.dto.CreateBookPageRequest;
import com.linpj.novel.create.pojo.dto.CreateBookUpdateRequest;
import com.linpj.novel.create.pojo.entity.BookInfo;
import com.linpj.novel.create.pojo.entity.CreateBook;
import com.linpj.novel.create.service.BookInfoService;
import com.linpj.novel.create.service.BookOwnershipService;
import com.linpj.novel.create.service.CreateBookService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class ChapterOwnershipControllerTest {
    private final BookOwnershipService ownership = mock(BookOwnershipService.class);
    private final CreateBookService chapters = mock(CreateBookService.class);
    private final BookInfoService books = mock(BookInfoService.class);
    private final CreationBookController controller = new CreationBookController(chapters, books, ownership);

    @Test
    void foreignChapterCannotBeEditedOrListedAndForeignBookCannotBePublished() {
        when(ownership.requireOwnedChapter(3L)).thenThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR));
        when(ownership.requireOwnedBook(5L)).thenThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR));
        CreateBookPageRequest page = new CreateBookPageRequest();
        page.setBookId(5L);
        ReadingController reading = new ReadingController(null, books, null, null, ownership);

        assertThrows(BusinessException.class,
                () -> controller.updateCreateBook(new CreateBookUpdateRequest(3L, "正文", null, null, null, 1L)));
        assertThrows(BusinessException.class, () -> controller.createBookPageByBookId(page));
        assertThrows(BusinessException.class, () -> reading.publishBook(
                new com.linpj.novel.create.pojo.dto.BookPublishRequest(5L, null)));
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
