package com.linpj.novel.create.module.kb.ingest;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.linpj.novel.create.module.kb.pojo.NovelRagChunk;
import com.linpj.novel.create.module.kb.mapper.NovelRagChunkMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 统一索引入口单元测试：metadata 契约（数值类型是过滤命中的命门）+ 章节幂等语义
 *
 * @author HL
 */
@ExtendWith(MockitoExtension.class)
class EmbeddingIndexServiceTest {

    @Mock private NovelRagChunkMapper chunkMapper;
    @Mock private PgVectorStore vectorStore;
    @Mock private PlatformTransactionManager txManager;
    @Mock private ObjectProvider<PlatformTransactionManager> txManagerProvider;
    @Captor private ArgumentCaptor<List<Document>> documentsCaptor;

    private AtomicLong idSeq;
    private EmbeddingIndexService service;

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), NovelRagChunk.class);
    }

    @BeforeEach
    void setUp() {
        idSeq = new AtomicLong(1000L);
        lenient().when(txManagerProvider.getIfAvailable()).thenReturn(txManager);
        lenient().when(txManager.getTransaction(any(TransactionDefinition.class)))
                .thenAnswer(inv -> new SimpleTransactionStatus());
        service = new EmbeddingIndexService(chunkMapper, vectorStore, new ChunkingService());
        ReflectionTestUtils.setField(service, "embeddingModel", "test-embedding");
        ReflectionTestUtils.setField(service, "embeddingDim", 1024);
        // 模拟 BIGSERIAL 回填：insert 后分配递增 id（否则 metadata chunkId 为空，Document 构造会拒绝 null）
        lenient().when(chunkMapper.insert(any(NovelRagChunk.class)))
                .thenAnswer(invocation -> {
                    NovelRagChunk row = invocation.getArgument(0);
                    row.setId(idSeq.incrementAndGet());
                    return 1;
                });
    }

    private EmbeddingIndexService txAwareService() {
        EmbeddingIndexService txService = new EmbeddingIndexService(
                chunkMapper, vectorStore, new ChunkingService(), txManagerProvider);
        ReflectionTestUtils.setField(txService, "embeddingModel", "test-embedding");
        ReflectionTestUtils.setField(txService, "embeddingDim", 1024);
        return txService;
    }

    private static NovelRagChunk existingChunk(long id) {
        NovelRagChunk chunk = new NovelRagChunk();
        chunk.setId(id);
        chunk.setStatus("READY");
        return chunk;
    }

    private static String multiChunkContent(int count) {
        // 每段 420 字独立成块（> TARGET_SIZE 400 且 <= MAX_SIZE 500）
        List<String> paragraphs = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            paragraphs.add(String.format("段%03d", i).repeat(84));
        }
        return String.join("\n", paragraphs);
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
        EmbeddingIndexService txService = txAwareService();
        String content = "章".repeat(600); // 单段 600 字：硬切 500 + 100，聚合后 2 块
        List<Integer> insertedSeqs = new ArrayList<>();
        List<String> insertedStatuses = new ArrayList<>();
        when(chunkMapper.insert(any(NovelRagChunk.class))).thenAnswer(inv -> {
            NovelRagChunk row = inv.getArgument(0);
            insertedSeqs.add(row.getSeq());
            insertedStatuses.add(row.getStatus());
            row.setId(idSeq.incrementAndGet());
            return 1;
        });
        when(chunkMapper.selectList(any())).thenReturn(List.of(existingChunk(500L)));

        int chunks = txService.indexChapter(1L, 3, content);

        assertEquals(2, chunks);
        assertEquals(List.of(-1, -2), insertedSeqs);
        assertEquals(List.of("PENDING", "PENDING"), insertedStatuses);

        InOrder order = inOrder(txManager, chunkMapper, vectorStore);
        // T1：写 PENDING + 负序号并提交
        order.verify(txManager).getTransaction(any());
        order.verify(chunkMapper, times(2)).insert(any(NovelRagChunk.class));
        order.verify(txManager).commit(any());
        // 事务外写向量
        order.verify(vectorStore).add(documentsCaptor.capture());
        // T2：查旧块 → 删旧块 → 新块翻正 seq 并置 READY → 提交
        order.verify(txManager).getTransaction(any());
        order.verify(chunkMapper).selectList(any());
        order.verify(chunkMapper).delete(any());
        order.verify(chunkMapper, times(2)).update(isNull(), any());
        order.verify(txManager).commit(any());
        // 尽力清理旧向量
        ArgumentCaptor<Filter.Expression> filterCaptor = ArgumentCaptor.forClass(Filter.Expression.class);
        order.verify(vectorStore).delete(filterCaptor.capture());
        assertCompare(filterCaptor.getValue(), Filter.ExpressionType.IN, "chunkId", List.of(500L));

        List<Document> docs = documentsCaptor.getValue();
        assertEquals(2, docs.size());
        for (Document doc : docs) {
            assertEquals(1L, doc.getMetadata().get("bookId"));
            assertEquals(3, doc.getMetadata().get("chapterNum"));
            assertEquals("CHAPTER", doc.getMetadata().get("kind"));
            assertInstanceOf(Long.class, doc.getMetadata().get("chunkId"));
        }

        ArgumentCaptor<Wrapper<NovelRagChunk>> updateCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(chunkMapper, times(2)).update(isNull(), updateCaptor.capture());
        List<LambdaUpdateWrapper<NovelRagChunk>> updates = updateCaptor.getAllValues().stream()
                .map(w -> (LambdaUpdateWrapper<NovelRagChunk>) w)
                .toList();
        assertTrue(updates.get(0).getSqlSet().contains("seq") && updates.get(0).getSqlSet().contains("status"));
        assertTrue(updates.get(0).getParamNameValuePairs().containsValue(0));
        assertTrue(updates.get(0).getParamNameValuePairs().containsValue("READY"));
        assertTrue(updates.get(1).getParamNameValuePairs().containsValue(1));
        assertTrue(updates.get(1).getParamNameValuePairs().containsValue("READY"));

        ArgumentCaptor<Wrapper<NovelRagChunk>> deleteCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(chunkMapper).delete(deleteCaptor.capture());
        LambdaQueryWrapper<NovelRagChunk> delWrapper = (LambdaQueryWrapper<NovelRagChunk>) deleteCaptor.getValue();
        String delSql = delWrapper.getSqlSegment();
        assertTrue(delSql.contains("book_id") && delSql.contains("chapter_num")
                && delSql.contains("chunk_type") && delSql.contains("status"), delSql);
        assertTrue(delWrapper.getParamNameValuePairs().containsValue("PENDING"));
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
    void indexSettingContentSwapsByPageIdAfterVectorAdd() {
        when(chunkMapper.selectList(any())).thenReturn(List.of(existingChunk(770L)));

        service.indexSettingContent(1L, 77L, "林澈，三清山弟子。");

        InOrder order = inOrder(chunkMapper, vectorStore);
        order.verify(chunkMapper).insert(any(NovelRagChunk.class));
        order.verify(vectorStore).add(anyList());
        order.verify(chunkMapper).selectList(any());
        order.verify(chunkMapper).delete(any());
        order.verify(chunkMapper).update(isNull(), any());
        ArgumentCaptor<Filter.Expression> filterCaptor = ArgumentCaptor.forClass(Filter.Expression.class);
        order.verify(vectorStore).delete(filterCaptor.capture());
        assertCompare(filterCaptor.getValue(), Filter.ExpressionType.IN, "chunkId", List.of(770L));

        ArgumentCaptor<Wrapper<NovelRagChunk>> deleteCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(chunkMapper).delete(deleteCaptor.capture());
        LambdaQueryWrapper<NovelRagChunk> delWrapper = (LambdaQueryWrapper<NovelRagChunk>) deleteCaptor.getValue();
        assertTrue(delWrapper.getSqlSegment().contains("page_id"), delWrapper.getSqlSegment());
        assertTrue(delWrapper.getParamNameValuePairs().containsValue(77L));
        assertTrue(delWrapper.getParamNameValuePairs().containsValue("PENDING"));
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

    /** 事务拆分契约：三个入库入口均不得再带 @Transactional，避免向量化 HTTP 长占数据库连接 */
    @Test
    void indexingEntryMethodsAreNotTransactional() throws Exception {
        assertFalse(EmbeddingIndexService.class
                .getMethod("indexSourceContent", Long.class, Long.class, String.class)
                .isAnnotationPresent(Transactional.class));
        assertFalse(EmbeddingIndexService.class
                .getMethod("indexSettingContent", Long.class, Long.class, String.class)
                .isAnnotationPresent(Transactional.class));
        assertFalse(EmbeddingIndexService.class
                .getMethod("indexChapter", Long.class, Integer.class, String.class)
                .isAnnotationPresent(Transactional.class));
    }

    @Test
    void replacementFailureCompensatesOnlyPendingChunksAndPreservesOldReady() {
        EmbeddingIndexService txService = txAwareService();
        RuntimeException failure = new IllegalStateException("embedding timeout");
        doThrow(failure).when(vectorStore).add(anyList());

        RuntimeException thrown = assertThrows(IllegalStateException.class,
                () -> txService.indexSourceContent(1L, 9L, "段".repeat(600)));

        assertSame(failure, thrown);
        verify(chunkMapper, never()).update(any(), any());
        verify(chunkMapper, never()).selectList(any());

        ArgumentCaptor<Filter.Expression> filterCaptor = ArgumentCaptor.forClass(Filter.Expression.class);
        verify(vectorStore).delete(filterCaptor.capture());
        assertCompare(filterCaptor.getValue(), Filter.ExpressionType.IN, "chunkId", List.of(1001L, 1002L));

        ArgumentCaptor<Wrapper<NovelRagChunk>> deleteCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(chunkMapper).delete(deleteCaptor.capture());
        LambdaQueryWrapper<NovelRagChunk> delWrapper = (LambdaQueryWrapper<NovelRagChunk>) deleteCaptor.getValue();
        String sql = delWrapper.getSqlSegment();
        assertTrue(sql.contains("id") && sql.contains("status"), sql);
        assertFalse(sql.contains("source_id"), "补偿删除不得按 source_id 扫删旧 READY 块: " + sql);
        assertTrue(delWrapper.getParamNameValuePairs().containsValue(1001L));
        assertTrue(delWrapper.getParamNameValuePairs().containsValue(1002L));
        assertTrue(delWrapper.getParamNameValuePairs().containsValue("PENDING"));
        verify(txManager, times(2)).commit(any());
    }

    @Test
    void largeReplacementBatchesOldVectorCleanupAndBestEffortContinuesOnBatchError() {
        List<NovelRagChunk> oldChunks = LongStream.rangeClosed(1L, 205L)
                .mapToObj(EmbeddingIndexServiceTest::existingChunk)
                .toList();
        when(chunkMapper.selectList(any())).thenReturn(oldChunks);
        AtomicLong deleteCall = new AtomicLong();
        doAnswer(inv -> {
            if (deleteCall.incrementAndGet() == 1) {
                throw new RuntimeException("transient vector delete error");
            }
            return null;
        }).when(vectorStore).delete(any(Filter.Expression.class));

        int chunks = service.indexSourceContent(1L, 9L, "新的有效素材内容。");

        assertEquals(1, chunks);
        ArgumentCaptor<Filter.Expression> filterCaptor = ArgumentCaptor.forClass(Filter.Expression.class);
        verify(vectorStore, times(2)).delete(filterCaptor.capture());
        List<Filter.Expression> filters = filterCaptor.getAllValues();
        assertEquals(200, ((List<?>) ((Filter.Value) filters.get(0).right()).value()).size());
        assertEquals(5, ((List<?>) ((Filter.Value) filters.get(1).right()).value()).size());
    }

    @Test
    void largePendingCompensationBatchesVectorAndRowDeletesBy200() {
        String content = multiChunkContent(205);
        doThrow(new RuntimeException("embedding 503")).when(vectorStore).add(anyList());

        assertThrows(RuntimeException.class, () -> service.indexSourceContent(1L, 9L, content));

        ArgumentCaptor<Filter.Expression> filterCaptor = ArgumentCaptor.forClass(Filter.Expression.class);
        verify(vectorStore, times(2)).delete(filterCaptor.capture());
        assertEquals(200, ((List<?>) ((Filter.Value) filterCaptor.getAllValues().get(0).right()).value()).size());
        assertEquals(5, ((List<?>) ((Filter.Value) filterCaptor.getAllValues().get(1).right()).value()).size());
        verify(chunkMapper, times(2)).delete(any());
    }

    @Test
    void readMethodsFilterReadyStatus() {
        when(chunkMapper.selectCount(any())).thenReturn(1L);
        when(chunkMapper.selectList(any())).thenReturn(List.of());

        assertTrue(service.hasChapterChunks(1L, 2));
        assertEquals(1L, service.countChunks(1L));
        assertTrue(service.groupByChapter(1L).isEmpty());

        ArgumentCaptor<Wrapper<NovelRagChunk>> countCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(chunkMapper, times(2)).selectCount(countCaptor.capture());
        for (Wrapper<NovelRagChunk> wrapper : countCaptor.getAllValues()) {
            LambdaQueryWrapper<NovelRagChunk> lqw = (LambdaQueryWrapper<NovelRagChunk>) wrapper;
            assertTrue(lqw.getSqlSegment().contains("status"), lqw.getSqlSegment());
            assertTrue(lqw.getParamNameValuePairs().containsValue("READY"));
        }

        ArgumentCaptor<Wrapper<NovelRagChunk>> listCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(chunkMapper).selectList(listCaptor.capture());
        LambdaQueryWrapper<NovelRagChunk> groupWrapper = (LambdaQueryWrapper<NovelRagChunk>) listCaptor.getValue();
        assertTrue(groupWrapper.getSqlSegment().contains("status"), groupWrapper.getSqlSegment());
        assertTrue(groupWrapper.getParamNameValuePairs().containsValue("READY"));
    }
}
