package com.linpj.novel.create.module.kb.ingest;

import com.linpj.novel.create.module.kb.pojo.NovelRagChunk;
import com.linpj.novel.create.module.kb.mapper.NovelRagChunkMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 统一索引入口单元测试：metadata 契约（数值类型是过滤命中的命门）+ 章节幂等语义
 *
 * @author HL
 */
@ExtendWith(MockitoExtension.class)
class EmbeddingIndexServiceTest {

    @Mock private NovelRagChunkMapper chunkMapper;
    @Mock private PgVectorStore vectorStore;
    @Captor private org.mockito.ArgumentCaptor<List<Document>> documentsCaptor;

    private EmbeddingIndexService service;

    @BeforeEach
    void setUp() {
        service = new EmbeddingIndexService(chunkMapper, vectorStore, new ChunkingService());
        ReflectionTestUtils.setField(service, "embeddingModel", "test-embedding");
        ReflectionTestUtils.setField(service, "embeddingDim", 1024);
        // 模拟 BIGSERIAL 回填：insert 后分配递增 id（否则 metadata chunkId 为空，Document 构造会拒绝 null）
        org.mockito.Mockito.lenient().when(chunkMapper.insert(any(NovelRagChunk.class)))
                .thenAnswer(invocation -> {
                    NovelRagChunk row = invocation.getArgument(0);
                    row.setId(System.nanoTime());
                    return 1;
                });
    }

    // ------------------------------------------------------------------
    // metadata 契约（§3.3）
    // ------------------------------------------------------------------

    @Test
    void metadataContractNumbersNotStrings() {
        NovelRagChunk row = new NovelRagChunk();
        row.setId(345L);
        row.setBookId(12L);
        row.setChunkType("REFERENCE");
        row.setSourceId(7L);
        row.setChapterNum(null);

        Map<String, Object> metadata = service.buildMetadata(row);

        // bookId / chunkId / sourceId 必须是数值（Long）——写成字符串会让书级过滤恒空
        assertInstanceOf(Long.class, metadata.get("bookId"));
        assertInstanceOf(Long.class, metadata.get("chunkId"));
        assertInstanceOf(Long.class, metadata.get("sourceId"));
        assertEquals(12L, metadata.get("bookId"));
        assertEquals(345L, metadata.get("chunkId"));
        assertEquals("REFERENCE", metadata.get("kind"));
        assertEquals("test-embedding", metadata.get("embeddingModel"));
        assertEquals(1024, metadata.get("dim"));
    }

    @Test
    void chapterMetadataCarriesChapterNumAsNumber() {
        NovelRagChunk row = new NovelRagChunk();
        row.setId(1L);
        row.setBookId(2L);
        row.setChunkType("CHAPTER");
        row.setChapterNum(5);

        Map<String, Object> metadata = service.buildMetadata(row);

        assertEquals(5, metadata.get("chapterNum"));
        assertInstanceOf(Integer.class, metadata.get("chapterNum"));
    }

    // ------------------------------------------------------------------
    // 入库 / 幂等语义
    // ------------------------------------------------------------------

    private static void assertCompare(Filter.Expression expression, Filter.ExpressionType type,
                                      String key, Object value) {
        assertEquals(type, expression.type());
        assertEquals(new Filter.Key(key), expression.left());
        assertEquals(new Filter.Value(value), expression.right());
    }

    private static void assertAnd(Filter.Expression expression, Filter.Operand left, Filter.Operand right) {
        assertEquals(Filter.ExpressionType.AND, expression.type());
        assertEquals(left, expression.left());
        assertEquals(right, expression.right());
    }

    @Test
    void indexChapterWritesVectorsWithFullMetadata() {
        String content = "章".repeat(600); // 单段 600 字：硬切 500 + 100，聚合后 2 块

        int chunks = service.indexChapter(1L, 3, content);

        assertEquals(2, chunks);
        verify(chunkMapper).delete(any());
        ArgumentCaptor<Filter.Expression> filterCaptor = ArgumentCaptor.forClass(Filter.Expression.class);
        verify(vectorStore).delete(filterCaptor.capture());
        // bookId == 1 && chapterNum == 3 && kind == 'CHAPTER'
        Filter.Expression outer = filterCaptor.getValue();
        assertEquals(Filter.ExpressionType.AND, outer.type());
        Filter.Expression inner = assertInstanceOf(Filter.Expression.class, outer.left());
        assertEquals(Filter.ExpressionType.AND, inner.type());
        assertCompare((Filter.Expression) inner.left(), Filter.ExpressionType.EQ, "bookId", 1L);
        assertCompare((Filter.Expression) inner.right(), Filter.ExpressionType.EQ, "chapterNum", 3);
        assertCompare((Filter.Expression) outer.right(), Filter.ExpressionType.EQ, "kind", "CHAPTER");
        verify(vectorStore).add(anyList());
    }

    @Test
    void indexChapterSkipsWhenChapterNumMissing() {
        int chunks = service.indexChapter(1L, null, "内容");

        assertEquals(0, chunks);
        verify(vectorStore, never()).add(anyList());
        verify(chunkMapper, never()).delete(any());
    }

    @Test
    void deleteSourceFiltersBySourceIdOnly() {
        service.deleteSource(9L);

        ArgumentCaptor<Filter.Expression> filterCaptor = ArgumentCaptor.forClass(Filter.Expression.class);
        verify(vectorStore).delete(filterCaptor.capture());
        assertCompare(filterCaptor.getValue(), Filter.ExpressionType.EQ, "sourceId", 9L);
        verify(chunkMapper).delete(any());
    }

    @Test
    void deleteBookFiltersByBookId() {
        service.deleteBook(4L);

        ArgumentCaptor<Filter.Expression> filterCaptor = ArgumentCaptor.forClass(Filter.Expression.class);
        verify(vectorStore).delete(filterCaptor.capture());
        assertCompare(filterCaptor.getValue(), Filter.ExpressionType.EQ, "bookId", 4L);
        verify(chunkMapper).delete(any());
    }

    @Test
    void deleteSettingChunksFiltersByBookAndKind() {
        service.deleteSettingChunks(4L);

        ArgumentCaptor<Filter.Expression> filterCaptor = ArgumentCaptor.forClass(Filter.Expression.class);
        verify(vectorStore).delete(filterCaptor.capture());
        assertAnd(filterCaptor.getValue(),
                new Filter.Expression(Filter.ExpressionType.EQ,
                        new Filter.Key("bookId"), new Filter.Value(4L)),
                new Filter.Expression(Filter.ExpressionType.EQ,
                        new Filter.Key("kind"), new Filter.Value("SETTING")));
    }

    @Test
    void indexSettingContentDeletesByPageId() {
        service.indexSettingContent(1L, 77L, "林澈，三清山弟子。");

        ArgumentCaptor<Filter.Expression> filterCaptor = ArgumentCaptor.forClass(Filter.Expression.class);
        verify(vectorStore).delete(filterCaptor.capture());
        assertCompare(filterCaptor.getValue(), Filter.ExpressionType.EQ, "pageId", 77L);
        verify(vectorStore).add(anyList());
    }

    @Test
    void emptyContentIndexesNothing() {
        int chunks = service.indexSourceContent(1L, 5L, "  ");

        assertEquals(0, chunks);
        verify(vectorStore, never()).add(anyList());
    }

    @Test
    void indexSourceBuildsDocumentsWithContractMetadata() {
        service.indexSourceContent(1L, 5L, "林澈是三清山弟子，持青锋剑，性格沉静。他奉师命下山查访失踪的同门。");

        verify(vectorStore).add(documentsCaptor.capture());
        List<Document> documents = documentsCaptor.getValue();
        org.junit.jupiter.api.Assertions.assertFalse(documents.isEmpty());
        for (Document doc : documents) {
            Map<String, Object> metadata = doc.getMetadata();
            assertEquals(1L, metadata.get("bookId"));
            assertEquals(5L, metadata.get("sourceId"));
            assertEquals("REFERENCE", metadata.get("kind"));
            assertInstanceOf(Long.class, metadata.get("chunkId"));
        }
    }

    @Test
    void vectorDeleteFailurePropagatesInsteadOfSwallowing() {
        org.mockito.Mockito.doThrow(new RuntimeException("filter parse error"))
                .when(vectorStore).delete(any(Filter.Expression.class));

        // 向量删除失败必须向上抛：静默吞掉会留孤儿向量（chunkId 悬空仍可被相似度召回成陈旧证据）
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> service.deleteSource(9L));

        verify(chunkMapper, never()).delete(any());
    }

    /** 原子性契约：章节/设定入库与素材入库（indexSourceContent）一样须在事务内（chunk 行整批回滚，不留半截 READY） */
    @Test
    void chapterAndSettingIndexingAreTransactional() throws Exception {
        org.junit.jupiter.api.Assertions.assertTrue(
                EmbeddingIndexService.class.getMethod("indexChapter", Long.class, Integer.class, String.class)
                        .isAnnotationPresent(org.springframework.transaction.annotation.Transactional.class));
        org.junit.jupiter.api.Assertions.assertTrue(
                EmbeddingIndexService.class.getMethod("indexSettingContent", Long.class, Long.class, String.class)
                        .isAnnotationPresent(org.springframework.transaction.annotation.Transactional.class));
    }
}
