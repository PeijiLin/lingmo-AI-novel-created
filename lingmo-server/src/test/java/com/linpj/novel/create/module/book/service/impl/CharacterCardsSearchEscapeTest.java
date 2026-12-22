package com.linpj.novel.create.module.book.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import com.linpj.novel.create.module.book.mapper.CharacterCardsMapper;
import com.linpj.novel.create.module.book.entity.CharacterCards;
import com.linpj.novel.create.module.book.service.CharacterRelationshipsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

/** BUG-15 回归：搜索 LIKE 的通配符须转义，% / _ 只按字面匹配。 */
class CharacterCardsSearchEscapeTest {

    private CharacterCardsServiceImpl service;

    @BeforeAll
    static void initEntityMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                CharacterCards.class);
    }

    @BeforeEach
    void setUp() {
        service = spy(new CharacterCardsServiceImpl(
                mock(CharacterCardsMapper.class), mock(CharacterRelationshipsService.class)));
        doReturn(List.of()).when(service).list(any(Wrapper.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void percentKeywordIsEscaped() {
        service.searchCharacterCards(11L, "%");

        ArgumentCaptor<Wrapper<CharacterCards>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(service).list(captor.capture());
        LambdaQueryWrapper<CharacterCards> wrapper = (LambdaQueryWrapper<CharacterCards>) captor.getValue();
        String sql = wrapper.getSqlSegment();
        assertTrue(sql.contains("ESCAPE"), sql);
        boolean escapedParam = wrapper.getParamNameValuePairs().values().stream()
                .anyMatch(v -> v != null && String.valueOf(v).contains("\\%"));
        assertTrue(escapedParam, wrapper.getParamNameValuePairs().toString());
    }
}
