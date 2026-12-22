package com.linpj.novel.create.module.book.controller;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.pojo.CharacterRelationships;
import com.linpj.novel.create.module.book.pojo.CharacterCardsVo;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import com.linpj.novel.create.module.book.service.CharacterRelationshipsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** BUG-11 回归：关系边两端角色必须存在且属于同书，强度须在约定范围内。 */
class CharacterRelationshipControllerTest {

    private CharacterRelationshipsService relationships;
    private CharacterCardsService cards;
    private BookOwnershipService ownership;
    private CharacterRelationshipController controller;

    @BeforeEach
    void setUp() {
        relationships = mock(CharacterRelationshipsService.class);
        cards = mock(CharacterCardsService.class);
        ownership = mock(BookOwnershipService.class);
        controller = new CharacterRelationshipController(relationships, cards, ownership);
    }

    private CharacterRelationships edge(Long from, Long to, Integer intensity) {
        CharacterRelationships e = new CharacterRelationships();
        e.setBookId(11L);
        e.setFromCharacterId(from);
        e.setToCharacterId(to);
        e.setRelationshipType("青梅竹马");
        e.setIntensity(intensity);
        return e;
    }

    private CharacterCardsVo cardOf(Long bookId) {
        CharacterCardsVo vo = new CharacterCardsVo();
        vo.setBookId(bookId);
        return vo;
    }

    @Test
    void addRejectsIntensityOutOfRange() {
        assertThrows(BusinessException.class, () -> controller.add(edge(1L, 2L, 99)));
        verify(relationships, never()).save(any(CharacterRelationships.class));
    }

    @Test
    void addRejectsUnknownTargetCharacter() {
        when(cards.getCharacterCardById(1L)).thenReturn(cardOf(11L));
        when(cards.getCharacterCardById(999L))
                .thenThrow(new BusinessException(ErrorCode.NOT_FOUND_ERROR, "请求数据不存在"));

        assertThrows(BusinessException.class, () -> controller.add(edge(1L, 999L, 5)));
        verify(relationships, never()).save(any(CharacterRelationships.class));
    }

    @Test
    void addRejectsCharacterFromOtherBook() {
        when(cards.getCharacterCardById(1L)).thenReturn(cardOf(11L));
        when(cards.getCharacterCardById(2L)).thenReturn(cardOf(99L));

        assertThrows(BusinessException.class, () -> controller.add(edge(1L, 2L, 5)));
        verify(relationships, never()).save(any(CharacterRelationships.class));
    }

    @Test
    void addAllowsValidEdge() {
        when(cards.getCharacterCardById(1L)).thenReturn(cardOf(11L));
        when(cards.getCharacterCardById(2L)).thenReturn(cardOf(11L));
        when(relationships.save(any(CharacterRelationships.class))).thenReturn(true);

        assertEquals(200, controller.add(edge(1L, 2L, 7)).getCode());
    }

    @Test
    void addReturnsDatabaseIdWhenSaveDoesNotBackfill() {
        when(cards.getCharacterCardById(1L)).thenReturn(cardOf(11L));
        when(cards.getCharacterCardById(2L)).thenReturn(cardOf(11L));
        when(relationships.save(any(CharacterRelationships.class))).thenReturn(true);
        CharacterRelationships persisted = new CharacterRelationships();
        persisted.setId(42L);
        when(relationships.getOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(persisted);

        assertEquals(42L, controller.add(edge(1L, 2L, 7)).getData());
    }

    @Test
    void listRejectsNonOwner() {
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容"))
                .when(ownership).requireOwnedBook(11L);

        assertThrows(BusinessException.class, () -> controller.list(11L));
        verify(relationships, never()).listForBook(11L);
    }
}
