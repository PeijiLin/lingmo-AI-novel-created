package com.linpj.novel.create.module.kb.service.impl;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.kb.entity.KnowledgeBase;
import com.linpj.novel.create.module.kb.entity.NovelKbSource;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.kb.service.KnowledgeBaseService;
import com.linpj.novel.create.module.kb.ingest.EmbeddingIndexService;
import com.linpj.novel.create.module.kb.ingest.KbSourceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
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
        ReflectionTestUtils.setField(service, "embeddingApiKey", "sk-real-key-123");
        kb = new KnowledgeBase();
        kb.setId(KB_ID);
        kb.setBookId(BOOK_ID);
        kb.setUserId(OWNER);
        when(knowledgeBases.getById(KB_ID)).thenReturn(kb);
    }

    @Test
    void uploadContentOverSizeLimitRejectedBeforeIngest() {
        String huge = "x".repeat(500_001);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.uploadContent(huge, KB_ID));

        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
        verify(sources, never()).createManual(any(), any(), anyString());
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
        when(ownership.requireOwnedBook(BOOK_ID)).thenReturn(new com.linpj.novel.create.module.book.entity.BookInfo());
        MultipartFile file = mock(MultipartFile.class);
        when(file.getOriginalFilename()).thenReturn("../../evil.txt");
        // DEF-10：守卫与 Tika 各读一次流，mock 需返回两个独立实例
        when(file.getInputStream()).thenReturn(
                new ByteArrayInputStream("hello world".getBytes()),
                new ByteArrayInputStream("hello world".getBytes()));
        NovelKbSource source = new NovelKbSource();
        source.setId(9L);
        when(sources.upsertUpload(eq(BOOK_ID), eq(OWNER), eq("evil.txt"), any())).thenReturn(source);
        when(embeddings.indexSourceContent(eq(BOOK_ID), eq(9L), anyString())).thenReturn(0);

        assertThrows(BusinessException.class, () -> service.uploadFile(file, KB_ID));
        verify(sources).upsertUpload(eq(BOOK_ID), eq(OWNER), eq("evil.txt"), any());
    }

    @Test
    void uploadContentDeletesSourceWhenEmbeddingThrows() {
        when(ownership.requireOwnedBook(BOOK_ID)).thenReturn(new com.linpj.novel.create.module.book.entity.BookInfo());
        NovelKbSource source = new NovelKbSource();
        source.setId(9L);
        when(sources.createManual(eq(BOOK_ID), eq(OWNER), anyString())).thenReturn(source);
        when(embeddings.indexSourceContent(eq(BOOK_ID), eq(9L), anyString()))
                .thenThrow(new RuntimeException("HTTP 401 - Incorrect API key provided upstream-secret"));

        BusinessException ex = assertThrows(BusinessException.class, () -> service.uploadContent("hello world content", KB_ID));

        assertFalse(ex.getMessage().contains("401"), "上游错误细节不得回显: " + ex.getMessage());
        assertFalse(ex.getMessage().contains("Incorrect"), "上游错误细节不得回显: " + ex.getMessage());
        // 新来源失败：入库事务已回滚且无原文可重试，删孤儿行而非永久 FAILED（QA D1）
        verify(sources).deleteSource(9L);
    }

    @Test
    void uploadContentRejectsWhenEmbeddingNotConfigured() {
        ReflectionTestUtils.setField(service, "embeddingApiKey", "sk-xxxx");
        when(ownership.requireOwnedBook(BOOK_ID)).thenReturn(new com.linpj.novel.create.module.book.entity.BookInfo());

        assertThrows(BusinessException.class, () -> service.uploadContent("hello", KB_ID));
        verify(sources, never()).createManual(anyLong(), anyLong(), anyString());
    }

    @Test
    void uploadFileRejectsEmptyFileWithoutCreatingSource() throws Exception {
        when(ownership.requireOwnedBook(BOOK_ID)).thenReturn(new com.linpj.novel.create.module.book.entity.BookInfo());
        MultipartFile file = mock(MultipartFile.class);
        when(file.isEmpty()).thenReturn(true);
        when(file.getOriginalFilename()).thenReturn("empty.txt");

        assertThrows(BusinessException.class, () -> service.uploadFile(file, KB_ID));
        verify(sources, never()).upsertUpload(anyLong(), anyLong(), anyString(), any());
    }

    @Test
    void uploadFileDeletesNewSourceWhenEmbeddingThrows() throws Exception {
        when(ownership.requireOwnedBook(BOOK_ID)).thenReturn(new com.linpj.novel.create.module.book.entity.BookInfo());
        MultipartFile file = mock(MultipartFile.class);
        when(file.getOriginalFilename()).thenReturn("ok.txt");
        // DEF-10：守卫与 Tika 各读一次流，mock 需返回两个独立实例
        when(file.getInputStream()).thenReturn(
                new ByteArrayInputStream("hello world content for chunking".getBytes()),
                new ByteArrayInputStream("hello world content for chunking".getBytes()));
        NovelKbSource source = new NovelKbSource();
        source.setId(9L);
        source.setNewlyCreated(true);
        when(sources.upsertUpload(eq(BOOK_ID), eq(OWNER), eq("ok.txt"), any())).thenReturn(source);
        when(embeddings.indexSourceContent(eq(BOOK_ID), eq(9L), anyString()))
                .thenThrow(new RuntimeException("HTTP 401 - Incorrect API key provided upstream-secret"));

        BusinessException ex = assertThrows(BusinessException.class, () -> service.uploadFile(file, KB_ID));

        assertFalse(ex.getMessage().contains("Incorrect"), "上游错误细节不得回显: " + ex.getMessage());
        verify(sources).deleteSource(9L);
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
