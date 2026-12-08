package com.linpj.novel.create.service.impl;

import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.pojo.entity.KnowledgeBase;
import com.linpj.novel.create.pojo.entity.NovelKbSource;
import com.linpj.novel.create.service.BookOwnershipService;
import com.linpj.novel.create.service.KnowledgeBaseService;
import com.linpj.novel.create.service.ingest.EmbeddingIndexService;
import com.linpj.novel.create.service.ingest.KbSourceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 素材入库必须校验知识库归属，并且不能把上传文件名原样当成本地路径。 */
class CustomizeKnowledgeBaseUploadTest {

    private static final Long KB_ID = 1L;
    private static final Long BOOK_ID = 8L;
    private static final Long OWNER = 6L;

    private KnowledgeBaseService knowledgeBases;
    private KbSourceService sources;
    private EmbeddingIndexService embeddings;
    private BookOwnershipService ownership;
    private CustomizeKnowledgeBaseServiceImpl service;
    private KnowledgeBase kb;

    @BeforeEach
    void setUp() {
        knowledgeBases = mock(KnowledgeBaseService.class);
        sources = mock(KbSourceService.class);
        embeddings = mock(EmbeddingIndexService.class);
        ownership = mock(BookOwnershipService.class);
        service = new CustomizeKnowledgeBaseServiceImpl(knowledgeBases, sources, embeddings, ownership);
        kb = new KnowledgeBase();
        kb.setId(KB_ID);
        kb.setBookId(BOOK_ID);
        kb.setUserId(OWNER);
        when(knowledgeBases.getById(KB_ID)).thenReturn(kb);
    }

    @Test
    void uploadContentRejectsAnotherUsersKnowledgeBase() {
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容"))
                .when(ownership).requireOwnedBook(BOOK_ID);

        assertThrows(BusinessException.class, () -> service.uploadContent("hello", KB_ID));
        verify(sources, never()).createManual(any(), any(), anyString());
    }

    @Test
    void uploadFileUsesBasenameOfOriginalFilename() throws Exception {
        when(ownership.requireOwnedBook(BOOK_ID)).thenReturn(new com.linpj.novel.create.pojo.entity.BookInfo());
        MultipartFile file = mock(MultipartFile.class);
        when(file.getOriginalFilename()).thenReturn("../../evil.txt");
        when(file.getInputStream()).thenReturn(new ByteArrayInputStream("hello world".getBytes()));
        NovelKbSource source = new NovelKbSource();
        source.setId(9L);
        when(sources.upsertUpload(eq(BOOK_ID), eq(OWNER), eq("evil.txt"), any())).thenReturn(source);
        when(embeddings.indexSourceContent(eq(BOOK_ID), eq(9L), anyString())).thenReturn(0);

        assertThrows(BusinessException.class, () -> service.uploadFile(file, KB_ID));
        verify(sources).upsertUpload(eq(BOOK_ID), eq(OWNER), eq("evil.txt"), any());
    }

    @Test
    void uploadFileRejectsAnotherUsersKnowledgeBase() {
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR))
                .when(ownership).requireOwnedBook(BOOK_ID);
        MultipartFile file = mock(MultipartFile.class);

        assertThrows(BusinessException.class, () -> service.uploadFile(file, KB_ID));
        verify(embeddings, never()).indexSourceContent(any(), any(), anyString());
    }
}
