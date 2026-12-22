package com.linpj.novel.create.module.book.controller;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.dto.CharacterCardsAddRequest;
import com.linpj.novel.create.module.book.entity.BookInfo;
import com.linpj.novel.create.module.book.entity.CharacterCards;
import com.linpj.novel.create.module.book.vo.CharacterCardsVo;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 角色卡接口必须以作品归属为准，不能只按 id 操作。 */
class CharacterCardControllerOwnershipTest {

    private CharacterCardsService cards;
    private BookOwnershipService ownership;
    private CharacterCardController controller;

    private static final Long CARD_ID = 1978743650141601796L;
    private static final Long BOOK_ID = 8L;

    @BeforeEach
    void setUp() {
        cards = mock(CharacterCardsService.class);
        ownership = mock(BookOwnershipService.class);
        controller = new CharacterCardController(cards, ownership);
    }

    private CharacterCardsVo cardInBook(Long bookId) {
        CharacterCardsVo card = new CharacterCardsVo();
        card.setId(CARD_ID);
        card.setBookId(bookId);
        card.setName("角色");
        return card;
    }

    private void denyBook(Long bookId) {
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容"))
                .when(ownership).requireOwnedBook(bookId);
    }

    private void allowBook(Long bookId) {
        when(ownership.requireOwnedBook(bookId)).thenReturn(new BookInfo());
    }

    @Test
    void getByIdRejectsCardFromAnotherAuthorsBook() {
        when(cards.getCharacterCardById(CARD_ID)).thenReturn(cardInBook(BOOK_ID));
        denyBook(BOOK_ID);
        assertThrows(BusinessException.class, () -> controller.getCharacterCard(CARD_ID));
    }

    @Test
    void updateRejectsCardFromAnotherAuthorsBook() {
        when(cards.getCharacterCardById(CARD_ID)).thenReturn(cardInBook(BOOK_ID));
        denyBook(BOOK_ID);
        CharacterCards request = new CharacterCards();
        request.setId(CARD_ID);
        request.setBookId(BOOK_ID);
        assertThrows(BusinessException.class, () -> controller.updateCharacterCard(request));
        verify(cards, never()).updateCharacterCard(any());
    }

    @Test
    void deleteRejectsCardFromAnotherAuthorsBook() {
        when(cards.getCharacterCardById(CARD_ID)).thenReturn(cardInBook(BOOK_ID));
        denyBook(BOOK_ID);
        assertThrows(BusinessException.class, () -> controller.deleteCharacterCard(CARD_ID));
        verify(cards, never()).deleteCharacterCard(any());
    }

    @Test
    void projectListRejectsAnotherAuthorsBook() {
        denyBook(BOOK_ID);
        assertThrows(BusinessException.class, () -> controller.getCharacterCards(BOOK_ID));
        verify(cards, never()).getCharacterCardsByProjectId(any());
    }

    @Test
    void createRejectsAnotherAuthorsBook() {
        CharacterCardsAddRequest request = new CharacterCardsAddRequest();
        ReflectionTestUtils.setField(request, "bookId", BOOK_ID);
        ReflectionTestUtils.setField(request, "name", "新角色");
        denyBook(BOOK_ID);
        assertThrows(BusinessException.class, () -> controller.createCharacterCard(request));
        verify(cards, never()).createCharacterCard(any());
    }

    @Test
    void ownCardIsReturned() {
        CharacterCardsVo card = cardInBook(BOOK_ID);
        when(cards.getCharacterCardById(CARD_ID)).thenReturn(card);
        allowBook(BOOK_ID);
        assertEquals(CARD_ID, controller.getCharacterCard(CARD_ID).getData().getId());
    }

    @Test
    void updateUsesPersistedBookIdNotRequestBookId() {
        when(cards.getCharacterCardById(CARD_ID)).thenReturn(cardInBook(7L));
        allowBook(7L);
        CharacterCards request = new CharacterCards();
        request.setId(CARD_ID);
        request.setBookId(BOOK_ID); // 攻击者谎称自己拥有 8 号书
        when(cards.updateCharacterCard(any())).thenReturn(request);
        controller.updateCharacterCard(request);
        ArgumentCaptor<CharacterCards> captor = ArgumentCaptor.forClass(CharacterCards.class);
        verify(cards).updateCharacterCard(captor.capture());
        assertEquals(7L, captor.getValue().getBookId());
    }
}
