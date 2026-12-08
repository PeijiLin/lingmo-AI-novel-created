package com.linpj.novel.create.service.impl;

import com.linpj.novel.create.context.UserStatusContext;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.pojo.entity.KnowledgeBase;
import com.linpj.novel.create.service.ingest.EmbeddingIndexService;
import com.linpj.novel.create.service.ingest.KbSourceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 知识库删除必须以登录用户为准，不能只看 id。 */
class KnowledgeBaseOwnershipTest {

    private static final Long OWNER = 6L;
    private static final Long ATTACKER = 7L;
    private static final Long KB_ID = 2L;
    private static final Long BOOK_ID = 8L;

    private KbSourceService sources;
    private EmbeddingIndexService embeddings;
    private KnowledgeBaseServiceImpl service;

    @BeforeEach
    void setUp() {
        sources = mock(KbSourceService.class);
        embeddings = mock(EmbeddingIndexService.class);
        service = spy(new KnowledgeBaseServiceImpl(sources, embeddings));
    }

    @AfterEach
    void tearDown() {
        UserStatusContext.clear();
    }

    private KnowledgeBase kbOwnedBy(Long userId) {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(KB_ID);
        kb.setUserId(userId);
        kb.setBookId(BOOK_ID);
        return kb;
    }

    @Test
    void deleteRejectsAnotherUsersKnowledgeBase() {
        doReturn(kbOwnedBy(OWNER)).when(service).getById(KB_ID);
        UserStatusContext.set("userId", ATTACKER);

        assertThrows(BusinessException.class, () -> service.removeKnowledgeBaseCascade(KB_ID));
        verify(service, never()).removeById(KB_ID);
        verify(embeddings, never()).deleteBook(BOOK_ID);
    }

    @Test
    void deleteAllowsOwner() {
        doReturn(kbOwnedBy(OWNER)).when(service).getById(KB_ID);
        doReturn(true).when(service).removeById(KB_ID);
        when(sources.listByBook(BOOK_ID)).thenReturn(List.of());
        UserStatusContext.set("userId", OWNER);

        service.removeKnowledgeBaseCascade(KB_ID);

        verify(embeddings).deleteBook(BOOK_ID);
        verify(service).removeById(KB_ID);
    }

    @Test
    void deleteRequiresLogin() {
        doReturn(kbOwnedBy(OWNER)).when(service).getById(KB_ID);

        assertThrows(BusinessException.class, () -> service.removeKnowledgeBaseCascade(KB_ID));
        verify(service, never()).removeById(KB_ID);
    }
}
