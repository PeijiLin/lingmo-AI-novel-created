package com.linpj.novel.create.module.book.service.impl;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.book.mapper.CharacterCardsMapper;
import com.linpj.novel.create.module.book.dto.CharacterCardsAddRequest;
import com.linpj.novel.create.module.book.entity.CharacterCards;
import com.linpj.novel.create.module.book.service.CharacterRelationshipsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

/** BUG-11 回归：年龄必须在 DB 约束（0–3000）内于应用层前置校验，不再打到数据库报错。 */
class CharacterCardsAgeValidationTest {

    private CharacterCardsServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new CharacterCardsServiceImpl(
                mock(CharacterCardsMapper.class), mock(CharacterRelationshipsService.class)));
    }

    private CharacterCardsAddRequest ageRequest(int age) {
        CharacterCardsAddRequest req = new CharacterCardsAddRequest();
        ReflectionTestUtils.setField(req, "bookId", 11L);
        ReflectionTestUtils.setField(req, "name", "age-test");
        ReflectionTestUtils.setField(req, "age", age);
        return req;
    }

    @Test
    void createRejectsNegativeAge() {
        assertThrows(BusinessException.class, () -> service.createCharacterCard(ageRequest(-1)));
        verify(service, never()).save(any(CharacterCards.class));
    }

    @Test
    void createRejectsAgeAboveDbBound() {
        assertThrows(BusinessException.class, () -> service.createCharacterCard(ageRequest(99999)));
        verify(service, never()).save(any(CharacterCards.class));
    }

    @Test
    void updateRejectsNegativeAge() {
        CharacterCards upd = new CharacterCards();
        upd.setId(3L);
        upd.setAge(-2);

        assertThrows(BusinessException.class, () -> service.updateCharacterCard(upd));
        verify(service, never()).updateById(any(CharacterCards.class));
    }
}
