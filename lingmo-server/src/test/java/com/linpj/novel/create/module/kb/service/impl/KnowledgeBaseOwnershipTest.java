package com.linpj.novel.create.module.kb.service.impl;

import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.kb.dto.KnowledgeBaseDto;
import com.linpj.novel.create.module.kb.entity.KnowledgeBase;
import com.linpj.novel.create.module.kb.entity.NovelKbSource;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.kb.ingest.EmbeddingIndexService;
import com.linpj.novel.create.module.kb.ingest.KbSourceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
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
    private BookOwnershipService ownership;
    private KnowledgeBaseServiceImpl service;

    @BeforeEach
    void setUp() {
        sources = mock(KbSourceService.class);
        embeddings = mock(EmbeddingIndexService.class);
        ownership = mock(BookOwnershipService.class);
        service = spy(new KnowledgeBaseServiceImpl(sources, embeddings, ownership));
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
    void listSourcesRejectsNonOwner() {
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容"))
                .when(ownership).requireOwnedBook(BOOK_ID);

        assertThrows(BusinessException.class, () -> service.listSources(BOOK_ID));
        verify(sources, never()).listByBook(BOOK_ID);
    }

    @Test
    void listSourcesAllowsOwner() {
        when(sources.listByBook(BOOK_ID)).thenReturn(List.of());

        assertEquals(0, service.listSources(BOOK_ID).size());
    }

    private NovelKbSource sourceOf(Long id) {
        NovelKbSource source = new NovelKbSource();
        source.setId(id);
        source.setBookId(BOOK_ID);
        source.setUserId(OWNER);
        return source;
    }

    @Test
    void removeSourceRejectsNonOwner() {
        when(sources.getById(9L)).thenReturn(sourceOf(9L));
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容"))
                .when(ownership).requireOwnedBook(BOOK_ID);

        assertThrows(BusinessException.class, () -> service.removeSource(9L));
        verify(sources, never()).deleteSource(9L);
    }

    @Test
    void removeSourceAllowsOwner() {
        when(sources.getById(9L)).thenReturn(sourceOf(9L));

        service.removeSource(9L);

        verify(sources).deleteSource(9L);
    }

    @Test
    void addRejectsGhostBook() {
        UserStatusContext.set("userId", OWNER);
        doThrow(new BusinessException(ErrorCode.NOT_FOUND_ERROR, "作品不存在"))
                .when(ownership).requireOwnedBook(999L);
        KnowledgeBaseDto dto = new KnowledgeBaseDto();
        dto.setBookId(999L);
        dto.setName("幽灵库");

        assertThrows(BusinessException.class, () -> service.addKnowledgeBase(dto));
        verify(service, never()).save(any(KnowledgeBase.class));
    }

    @Test
    void addIgnoresClientSuppliedUserId() {
        UserStatusContext.set("userId", OWNER);
        doReturn(true).when(service).save(any(KnowledgeBase.class));
        KnowledgeBaseDto dto = new KnowledgeBaseDto();
        dto.setBookId(BOOK_ID);
        dto.setName("自有库");
        dto.setUserId(ATTACKER);

        service.addKnowledgeBase(dto);

        ArgumentCaptor<KnowledgeBase> captor = ArgumentCaptor.forClass(KnowledgeBase.class);
        verify(service).save(captor.capture());
        assertEquals(OWNER, captor.getValue().getUserId());
    }

    @Test
    void deleteRequiresLogin() {
        doReturn(kbOwnedBy(OWNER)).when(service).getById(KB_ID);

        assertThrows(BusinessException.class, () -> service.removeKnowledgeBaseCascade(KB_ID));
        verify(service, never()).removeById(KB_ID);
    }
}
