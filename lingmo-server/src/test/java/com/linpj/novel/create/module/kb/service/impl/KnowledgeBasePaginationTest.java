package com.linpj.novel.create.module.kb.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.kb.mapper.KnowledgeBaseMapper;
import com.linpj.novel.create.module.kb.dto.KnowledgeBasePageRequest;
import com.linpj.novel.create.module.kb.entity.KnowledgeBase;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.kb.ingest.EmbeddingIndexService;
import com.linpj.novel.create.module.kb.ingest.KbSourceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 知识库分页归一与章节分页同口径：负数拒绝、null 缺省、超大钳制 100。 */
class KnowledgeBasePaginationTest {

    private KnowledgeBaseServiceImpl service;
    private KnowledgeBaseMapper mapper;

    @BeforeEach
    void setUp() {
        service = spy(new KnowledgeBaseServiceImpl(
                mock(KbSourceService.class), mock(EmbeddingIndexService.class), mock(BookOwnershipService.class)));
        mapper = mock(KnowledgeBaseMapper.class);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        when(mapper.selectPage(any(Page.class), any(Wrapper.class))).thenReturn(new Page<>());
        UserStatusContext.set("userId", 3L);
    }

    @AfterEach
    void tearDown() {
        UserStatusContext.clear();
    }

    private KnowledgeBasePageRequest request(Integer pageNum, Integer pageSize) {
        KnowledgeBasePageRequest request = new KnowledgeBasePageRequest();
        request.setPageNum(pageNum);
        request.setPageSize(pageSize);
        return request;
    }

    @Test
    void negativeAndNullPagingNormalized() {
        assertThrows(BusinessException.class, () -> service.pageKnowledgeBase(request(1, -5)));
        verify(mapper, never()).selectPage(any(), any());

        service.pageKnowledgeBase(request(null, 100000));
        ArgumentCaptor<Page<KnowledgeBase>> captor = ArgumentCaptor.forClass(Page.class);
        verify(mapper).selectPage(captor.capture(), any(Wrapper.class));
        assertEquals(1, captor.getValue().getCurrent());
        assertEquals(100, captor.getValue().getSize());
    }
}
