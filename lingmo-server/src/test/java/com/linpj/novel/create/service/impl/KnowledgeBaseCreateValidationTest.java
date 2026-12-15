package com.linpj.novel.create.service.impl;

import com.linpj.novel.create.context.UserStatusContext;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.mapper.novel.KnowledgeBaseMapper;
import com.linpj.novel.create.pojo.dto.KnowledgeBaseDto;
import com.linpj.novel.create.pojo.entity.KnowledgeBase;
import com.linpj.novel.create.service.BookOwnershipService;
import com.linpj.novel.create.service.ingest.EmbeddingIndexService;
import com.linpj.novel.create.service.ingest.KbSourceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

/** 建库描述长度上限（与名称非空同口径在服务层拒绝，不落库）。 */
class KnowledgeBaseCreateValidationTest {

    private KnowledgeBaseServiceImpl service;
    private KnowledgeBaseMapper mapper;

    @BeforeEach
    void setUp() {
        service = spy(new KnowledgeBaseServiceImpl(
                mock(KbSourceService.class), mock(EmbeddingIndexService.class), mock(BookOwnershipService.class)));
        mapper = mock(KnowledgeBaseMapper.class);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        UserStatusContext.set("userId", 3L);
    }

    @AfterEach
    void tearDown() {
        UserStatusContext.clear();
    }

    @Test
    void overlongDescriptionRejected() {
        KnowledgeBaseDto dto = new KnowledgeBaseDto();
        dto.setName("宇宙设定库");
        dto.setDescription("描".repeat(501));

        BusinessException ex = assertThrows(BusinessException.class, () -> service.addKnowledgeBase(dto));

        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
        verify(mapper, never()).insert(any(KnowledgeBase.class));
    }
}
