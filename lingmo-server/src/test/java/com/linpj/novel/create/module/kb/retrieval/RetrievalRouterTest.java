package com.linpj.novel.create.module.kb.retrieval;

import com.linpj.novel.create.module.kb.pojo.NovelRagChunk;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
import com.linpj.novel.create.module.creation.mapper.BookSettlementMapper;
import com.linpj.novel.create.module.kb.mapper.NovelRagChunkMapper;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.mockito.ArgumentCaptor;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

/**
 * 检索路由单元测试：三段式主路径（实体定位→锚点下钻→相似度兜底）
 *
 * @author HL
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RetrievalRouterTest {

    @Mock private WikiPageService wikiPageService;
    @Mock private NovelRagChunkMapper chunkMapper;
    @Mock private BookSettlementMapper settlements;
    @Mock private org.springframework.ai.vectorstore.pgvector.PgVectorStore vectorStore;

    private RetrievalRouter router;

    @BeforeEach
    void setUp() {
        router = new RetrievalRouter(wikiPageService, chunkMapper, vectorStore, settlements);
        ReflectionTestUtils.setField(router, "ragEnabled", true);
    }

    private NovelWikiPage page(Long id, String type, String title) {
        NovelWikiPage page = new NovelWikiPage();
        page.setId(id);
        page.setBookId(1L);
        page.setEntityType(type);
        page.setEntityKey(type.toLowerCase() + ":" + id);
        page.setTitle(title);
        return page;
    }

    private NovelRagChunk settingChunk(Long id, Long pageId, String content) {
        NovelRagChunk chunk = new NovelRagChunk();
        chunk.setId(id);
        chunk.setBookId(1L);
        chunk.setPageId(pageId);
        chunk.setChunkType("SETTING");
        chunk.setSeq(0);
        chunk.setContent(content);
        return chunk;
    }

    // ------------------------------------------------------------------
    // ① 实体定位 + ② 锚点下钻（确定性路径，不走相似度）
    // ------------------------------------------------------------------

    @Test
    void aliasHitReturnsSettingChunksAndSimilarityOnlyFills() {
        NovelWikiPage linChe = page(1L, "CHARACTER", "林澈");
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of(linChe));
        when(wikiPageService.aliasesByPageIds(any())).thenReturn(Map.of(1L, List.of("林澈", "小林")));
        when(chunkMapper.selectList(any())).thenReturn(List.of(
                settingChunk(10L, 1L, "林澈系青云宗外门弟子，性沉静。")));
        // ①② 已得 1 条（不足 topK=4）：③ 兜底被调用补齐，但返回空
        when(vectorStore.similaritySearch(
                org.mockito.ArgumentMatchers.<org.springframework.ai.vectorstore.SearchRequest>any()))
                .thenReturn(List.of());

        List<RetrievalRouter.Evidence> evidences =
                router.retrieve(1L, "写林澈在雾隐涧发现断刀", 4);

        assertEquals(1, evidences.size());
        assertEquals(10L, evidences.get(0).chunkId());
        assertEquals(1L, evidences.get(0).pageId());
        assertEquals("SETTING", evidences.get(0).kind());
        assertEquals(null, evidences.get(0).score(), "①② 确定性路径无相似度分");
        // ③ 只做补齐（quota 满即短路——见 aliasHitFillsQuotaSkipsSimilarity）
        verify(vectorStore).similaritySearch(
                org.mockito.ArgumentMatchers.<org.springframework.ai.vectorstore.SearchRequest>any());
    }

    @Test
    void aliasHitFillsQuotaSkipsSimilarity() {
        NovelWikiPage linChe = page(1L, "CHARACTER", "林澈");
        NovelWikiPage suWan = page(2L, "CHARACTER", "苏晚");
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of(linChe, suWan));
        when(wikiPageService.aliasesByPageIds(any())).thenReturn(Map.of(1L, List.of("林澈")));
        when(wikiPageService.aliasesByPageIds(any())).thenReturn(Map.of(1L, List.of("林澈"), 2L, List.of("苏晚")));
        when(chunkMapper.selectList(any())).thenReturn(List.of(
                settingChunk(10L, 1L, "林澈设定。"),
                settingChunk(11L, 1L, "林澈第二块。"),
                settingChunk(12L, 1L, "林澈第三块。"),
                settingChunk(13L, 1L, "林澈第四块。")));

        // ①② 命中 4 块 = topK：不触发相似度（省 embedding 成本）
        List<RetrievalRouter.Evidence> evidences = router.retrieve(1L, "林澈与苏晚同行", 4);

        assertEquals(4, evidences.size());
        verifyNoInteractions(vectorStore);
    }

    @Test
    void noAliasHitFallsBackToSimilarity() {
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of(page(1L, "CHARACTER", "林澈")));
        when(wikiPageService.aliasesByPageIds(any())).thenReturn(Map.of(1L, List.of("林澈")));
        when(chunkMapper.selectList(any())).thenReturn(List.of());
        org.springframework.ai.document.Document doc =
                new org.springframework.ai.document.Document("青锋剑剑身刻有云纹。",
                        Map.of("chunkId", 77L, "kind", "REFERENCE", "bookId", 1L));
        org.springframework.ai.vectorstore.observation.VectorStoreObservationContext.Builder unused = null;
        when(vectorStore.similaritySearch(
                org.mockito.ArgumentMatchers.<org.springframework.ai.vectorstore.SearchRequest>any()))
                .thenReturn(List.of(doc));

        List<RetrievalRouter.Evidence> evidences = router.retrieve(1L, "青锋剑的来历", 4);

        assertEquals(1, evidences.size());
        assertEquals(77L, evidences.get(0).chunkId());
        assertEquals("REFERENCE", evidences.get(0).kind());
        verify(vectorStore).similaritySearch(
                org.mockito.ArgumentMatchers.<org.springframework.ai.vectorstore.SearchRequest>any());
    }

    @Test
    void shortQueryMatchesPrefixedAlias() {
        // QA D9：查询只写人名时应命中带前缀的别名/标题（反向包含），不再要求查询包含完整别名
        NovelWikiPage page = page(1L, "CHARACTER", "QA-沈砚");
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of(page));
        when(wikiPageService.aliasesByPageIds(any())).thenReturn(Map.of(1L, List.of("QA-沈砚")));
        when(chunkMapper.selectList(any())).thenReturn(List.of(
                settingChunk(10L, 1L, "沈砚系云澜宗弟子。")));

        List<RetrievalRouter.Evidence> evidences = router.retrieve(1L, "沈砚", 4);

        assertEquals(1, evidences.size());
        assertEquals(10L, evidences.get(0).chunkId());
    }

    @Test
    void titleCandidateMatchesWhenNoAlias() {
        // QA D9：无别名时标题本身也是定位候选
        NovelWikiPage page = page(1L, "PLACE", "青云山");
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of(page));
        when(wikiPageService.aliasesByPageIds(any())).thenReturn(Map.of(1L, List.of()));
        when(chunkMapper.selectList(any())).thenReturn(List.of(
                settingChunk(10L, 1L, "青云山在雾隐涧北侧。")));

        List<RetrievalRouter.Evidence> evidences = router.retrieve(1L, "青云山下雾气弥漫", 4);

        assertEquals(1, evidences.size());
    }

    @Test
    void similarityFailureKeepsCanonEvidence() {
        NovelWikiPage linChe = page(1L, "CHARACTER", "林澈");
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of(linChe));
        when(wikiPageService.aliasesByPageIds(any())).thenReturn(Map.of(1L, List.of("林澈")));
        when(chunkMapper.selectList(any())).thenReturn(List.of(
                settingChunk(10L, 1L, "林澈设定。")));
        // 只给 1 条正典证据（不足 topK），兜底通道抛错
        when(vectorStore.similaritySearch(
                org.mockito.ArgumentMatchers.<org.springframework.ai.vectorstore.SearchRequest>any()))
                .thenThrow(new RuntimeException("embedding down"));

        List<RetrievalRouter.Evidence> evidences = router.retrieve(1L, "林澈出剑", 4);

        assertEquals(1, evidences.size(), "兜底故障时①②正典证据照常返回");
    }

    @Test
    void duplicateChunkIdsNotReturnedTwice() {
        NovelWikiPage page = page(1L, "CHARACTER", "林澈");
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of(page));
        when(wikiPageService.aliasesByPageIds(any())).thenReturn(Map.of(1L, List.of("林澈")));
        when(chunkMapper.selectList(any())).thenReturn(List.of(settingChunk(10L, 1L, "林澈设定。")));
        // 兜底返回同一 chunkId=10
        org.springframework.ai.document.Document dup =
                new org.springframework.ai.document.Document("林澈设定。",
                        Map.of("chunkId", 10L, "kind", "SETTING"));
        when(vectorStore.similaritySearch(
                org.mockito.ArgumentMatchers.<org.springframework.ai.vectorstore.SearchRequest>any()))
                .thenReturn(List.of(dup));

        List<RetrievalRouter.Evidence> evidences = router.retrieve(1L, "林澈出剑", 4);

        assertEquals(1, evidences.size(), "同 chunkId 证据去重（回指唯一）");
    }

    @Test
    void shortAliasIgnored() {
        NovelWikiPage page = page(1L, "CHARACTER", "甲");
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of(page));
        when(wikiPageService.aliasesByPageIds(any())).thenReturn(Map.of(1L, List.of("甲"))); // 单字别名不做文本匹配
        when(chunkMapper.selectList(any())).thenReturn(List.of());
        when(vectorStore.similaritySearch(
                org.mockito.ArgumentMatchers.<org.springframework.ai.vectorstore.SearchRequest>any()))
                .thenReturn(List.of());

        router.locatePages(1L, "写甲乙丙丁的故事");
        assertTrue(router.locatePages(1L, "写甲乙丙丁的故事").isEmpty(), "单字别名不参与定位（误报不可接受）");
    }

    /**
     * 回归（QA D3）：相似度兜底的过滤键必须是元数据字段名本身（{@code bookId}）——
     * PgVector 转换器按 {@code $.{key}} 拼 JSONPath，写成 {@code metadata.bookId}
     * 会找不存在的嵌套字段而静默零召回。
     */
    @Test
    void similarityFilterUsesBookIdMetadataKey() {
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of());
        org.springframework.ai.document.Document doc =
                new org.springframework.ai.document.Document("青锋剑剑身刻有云纹。",
                        Map.of("chunkId", 77L, "kind", "REFERENCE", "bookId", 1L));
        when(vectorStore.similaritySearch(
                org.mockito.ArgumentMatchers.<SearchRequest>any()))
                .thenReturn(List.of(doc));

        List<RetrievalRouter.Evidence> evidences = router.retrieve(1L, "青锋剑的来历", 4);

        assertEquals(1, evidences.size());
        ArgumentCaptor<SearchRequest> captor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(vectorStore).similaritySearch(captor.capture());
        Filter.Expression filter = (Filter.Expression) captor.getValue().getFilterExpression();
        assertEquals(Filter.ExpressionType.EQ, filter.type());
        assertEquals("bookId", ((Filter.Key) filter.left()).key());
        assertEquals(1L, ((Filter.Value) filter.right()).value());
    }

    @Test
    void blankInputReturnsEmpty() {
        assertTrue(router.retrieve(1L, null, 4).isEmpty());
        assertTrue(router.retrieve(1L, "  ", 4).isEmpty());
        assertTrue(router.retrieve(null, "查询", 4).isEmpty());
    }

    /** N+1 回归：多页定位时别名只批量查一次、SETTING 块只查一次且带 LIMIT，不逐页查询。 */
    @Test
    void locateAndChunksUseSingleBatchQueries() {
        var p1 = page(1L, "CHARACTER", "林澈");
        var p2 = page(2L, "CHARACTER", "苏晚");
        var p3 = page(3L, "CHARACTER", "陆遥");
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of(p1, p2, p3));
        when(wikiPageService.aliasesByPageIds(any()))
                .thenReturn(Map.of(1L, List.of("林澈"), 2L, List.of("苏晚"), 3L, List.of("陆遥")));
        when(chunkMapper.selectList(any())).thenReturn(List.of(
                settingChunk(10L, 1L, "林澈设定。"), settingChunk(20L, 2L, "苏晚设定。")));

        List<RetrievalRouter.Evidence> evidences = router.retrieve(1L, "林澈与苏晚、陆遥同行", 4);

        assertEquals(2, evidences.size());
        verify(wikiPageService, org.mockito.Mockito.times(1)).aliasesByPageIds(any());
        verify(wikiPageService, org.mockito.Mockito.never()).aliasesOf(any());
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<NovelRagChunk>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(chunkMapper, org.mockito.Mockito.times(1)).selectList(captor.capture());
        // 无 Spring 上下文时先初始化该实体的 Lambda 列缓存，否则拼 SQL 片段会抛错
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new org.apache.ibatis.session.Configuration(), ""),
                NovelRagChunk.class);
        String sql = captor.getValue().getSqlSegment();
        assertTrue(sql.contains("IN"), "SETTING 块应一次 IN 查完所有命中页: " + sql);
        assertTrue(sql.contains("LIMIT 4"), "SETTING 块查询应在 SQL 层 LIMIT 而非内存截断: " + sql);
    }

    @Test
    void similarityAuthFailureRecordsBookWarning() {
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of());
        when(vectorStore.similaritySearch(
                org.mockito.ArgumentMatchers.<SearchRequest>any()))
                .thenThrow(new RuntimeException("401 Unauthorized: Incorrect API key provided"));

        router.retrieve(1L, "青锋剑的来历", 4);

        verify(settlements).markRagWarning(org.mockito.ArgumentMatchers.eq(1L),
                org.mockito.ArgumentMatchers.eq("EMBEDDING_AUTH"),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(java.time.Instant.class));
    }

    @Test
    void similaritySuccessClearsBookWarning() {
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of());
        when(vectorStore.similaritySearch(
                org.mockito.ArgumentMatchers.<SearchRequest>any()))
                .thenReturn(List.of());

        router.retrieve(1L, "青锋剑的来历", 4);

        verify(settlements).clearRagWarning(1L);
    }

    @Test
    void recentAuthWarningSkipsSimilaritySearch() {
        // 复现 2026-12-23 实测：Embedding Key 过期后每次检索都在相似度兜底上
        // 耗尽 Spring AI 重试退避（分钟级）。书级警告已登记时冷却窗内直接降级。
        NovelWikiPage linChe = page(1L, "CHARACTER", "林澈");
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of(linChe));
        when(wikiPageService.aliasesByPageIds(any())).thenReturn(Map.of(1L, List.of("林澈")));
        when(chunkMapper.selectList(any())).thenReturn(List.of(settingChunk(10L, 1L, "林澈设定。")));
        when(settlements.ragWarning(1L)).thenReturn(
                new BookSettlementMapper.RagWarning("EMBEDDING_AUTH", "嵌入鉴权失败", java.time.Instant.now()));

        var retrieval = router.retrieveWithStatus(1L, "林澈出剑", 4);

        assertEquals(1, retrieval.evidence().size(), "①②正典证据仍返回");
        assertTrue(retrieval.similarityDegraded(), "冷却窗内如实报告降级");
        verifyNoInteractions(vectorStore);
    }

    @Test
    void staleAuthWarningProbesSimilarityAgain() {
        // 冷却窗外放行一次探针：Key 修复后可自愈（成功清除警告），仍失败则重新登记刷新时间
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of());
        when(settlements.ragWarning(1L)).thenReturn(
                new BookSettlementMapper.RagWarning("EMBEDDING_AUTH", "嵌入鉴权失败",
                        java.time.Instant.now().minusSeconds(11 * 60)));
        when(vectorStore.similaritySearch(
                org.mockito.ArgumentMatchers.<SearchRequest>any()))
                .thenReturn(List.of());

        router.retrieve(1L, "青锋剑的来历", 4);

        verify(vectorStore).similaritySearch(
                org.mockito.ArgumentMatchers.<SearchRequest>any());
        verify(settlements).clearRagWarning(1L);
    }

    /** topK 钳制：调用方传超大 topK 时在服务层封顶，相似度通道与下钻都不放大。 */
    @Test
    void oversizedTopKIsClamped() {
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of());
        when(vectorStore.similaritySearch(
                org.mockito.ArgumentMatchers.<SearchRequest>any())).thenReturn(List.of());

        router.retrieve(1L, "青锋剑的来历", 100000);

        ArgumentCaptor<SearchRequest> captor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(vectorStore).similaritySearch(captor.capture());
        assertEquals(50, captor.getValue().getTopK());
    }

    @Test
    void retrieveWithStatusIsNotAnnotatedTransactionalAndFiltersReadySettingChunks() throws Exception {
        Method method = RetrievalRouter.class.getMethod("retrieveWithStatus", Long.class, String.class, Integer.class);
        assertNull(method.getAnnotation(Transactional.class), "retrieveWithStatus 不得挂 @Transactional，避免外部 HTTP 长占数据库连接");

        NovelWikiPage linChe = page(1L, "CHARACTER", "林澈");
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of(linChe));
        when(wikiPageService.aliasesByPageIds(any())).thenReturn(Map.of(1L, List.of("林澈")));
        when(chunkMapper.selectList(any())).thenReturn(List.of(settingChunk(10L, 1L, "林澈设定。")));
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of());

        router.retrieveWithStatus(1L, "林澈出剑", 4);

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<NovelRagChunk>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(chunkMapper).selectList(captor.capture());
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new org.apache.ibatis.session.Configuration(), ""),
                NovelRagChunk.class);
        String sql = captor.getValue().getSqlSegment();
        var params = ((com.baomidou.mybatisplus.core.conditions.AbstractWrapper<?, ?, ?>) captor.getValue())
                .getParamNameValuePairs();
        assertTrue(sql.contains("status ="), "Step ② 须显式过滤 status 列，排除 PENDING/STALE 行: " + sql);
        assertTrue(params.values().contains("READY"), "Step ② status 过滤值须为 READY: " + params);
    }

    @Test
    @SuppressWarnings("unchecked")
    void ragWarningWriteAndClearRunInsideRequiresNewTransaction() {
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        TransactionStatus txStatus = mock(TransactionStatus.class);
        ObjectProvider<PlatformTransactionManager> txProvider = mock(ObjectProvider.class);
        when(txProvider.getIfAvailable()).thenReturn(txManager);
        when(txManager.getTransaction(any(TransactionDefinition.class))).thenReturn(txStatus);

        RetrievalRouter txRouter = new RetrievalRouter(
                wikiPageService, chunkMapper, vectorStore, settlements, txProvider);
        ReflectionTestUtils.setField(txRouter, "ragEnabled", true);

        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of());

        // 场景一：相似度成功 -> similaritySearch 执行期间无事务，clearRagWarning 在 REQUIRES_NEW 中执行
        AtomicInteger txCountDuringSearchSuccess = new AtomicInteger(-1);
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenAnswer(invocation -> {
            txCountDuringSearchSuccess.set(org.mockito.Mockito.mockingDetails(txManager).getInvocations().size());
            return List.of();
        });

        txRouter.retrieveWithStatus(1L, "青锋剑的来历", 4);

        assertEquals(0, txCountDuringSearchSuccess.get(), "similaritySearch 调用期间不得开启数据库事务");
        ArgumentCaptor<TransactionDefinition> defCaptor = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(txManager, times(1)).getTransaction(defCaptor.capture());
        assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW, defCaptor.getValue().getPropagationBehavior());
        verify(settlements, times(1)).clearRagWarning(1L);
        verify(txManager, times(1)).commit(txStatus);

        // 场景二：相似度 401 鉴权失败 -> similaritySearch 执行期间无新增事务，markRagWarning 在 REQUIRES_NEW 中执行
        AtomicInteger txCountDuringSearchFailure = new AtomicInteger(-1);
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenAnswer(invocation -> {
            txCountDuringSearchFailure.set((int) org.mockito.Mockito.mockingDetails(txManager).getInvocations().stream()
                    .filter(inv -> inv.getMethod().getName().equals("getTransaction"))
                    .count());
            throw new RuntimeException("401 Unauthorized: Incorrect API key provided");
        });

        txRouter.retrieveWithStatus(1L, "青锋剑的来历", 4);

        assertEquals(1, txCountDuringSearchFailure.get(), "第二次 similaritySearch 调用期间不得开启新事务");
        verify(txManager, times(2)).getTransaction(defCaptor.capture());
        assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW, defCaptor.getValue().getPropagationBehavior());
        verify(settlements, times(1)).markRagWarning(
                org.mockito.ArgumentMatchers.eq(1L),
                org.mockito.ArgumentMatchers.eq("EMBEDDING_AUTH"),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(java.time.Instant.class));
        verify(txManager, times(2)).commit(txStatus);
        verify(txManager, never()).rollback(any());
    }

    @Test
    void longChapterDraftLocatesLateChapterEntityWhileTruncatingSimilarityQuery() {
        NovelWikiPage guZhao = page(2L, "CHARACTER", "顾昭");
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of(guZhao));
        when(wikiPageService.aliasesByPageIds(any())).thenReturn(Map.of(2L, List.of("顾昭")));
        when(chunkMapper.selectList(any())).thenReturn(List.of(
                settingChunk(20L, 2L, "顾昭系镇北军旧部，善使长枪。")));
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of());

        // 构造 3500 字长章草稿：正典角色"顾昭"仅出现在第 2800 字附近，末尾附带 Spring AI JSON Schema 噪声
        String prefix = "风卷残云过青石长街。".repeat(280);
        String suffix = "夜雨初歇，檐角滴水声渐密。".repeat(54);
        String draft = prefix + "顾昭横枪立于石桥尽头。" + suffix
                + "\n\nYour response should be in JSON format.\n"
                + "Do not include any explanations, only provide a RFC8259 compliant JSON response.\n"
                + "Here is the JSON Schema instance your output must adhere to:\n"
                + "```{\"type\":\"object\",\"properties\":{\"approved\":{\"type\":\"boolean\"}}}```\n";
        assertTrue(prefix.length() >= 2750 && prefix.length() <= 2850);
        assertTrue(draft.length() >= 3500);

        RetrievalRouter.Retrieval retrieval = router.retrieveWithStatus(1L, draft, 4);

        assertEquals(List.of(2L), retrieval.locatedPageIds(), "Step ① 须扫描完整正文并定位第 2800 字处的顾昭");
        assertEquals(1, retrieval.evidence().size());
        assertEquals(20L, retrieval.evidence().get(0).chunkId());

        ArgumentCaptor<SearchRequest> captor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(vectorStore).similaritySearch(captor.capture());
        String simQuery = captor.getValue().getQuery();
        assertTrue(simQuery.length() <= 1000, "Step ③ 向量查询须截断至 <=1000 字，实际=" + simQuery.length());
        assertTrue(!simQuery.contains("Your response should be in JSON format"),
                "Step ③ 向量查询不得包含 JSON Schema 噪声: " + simQuery);
        assertTrue(!simQuery.contains("JSON Schema instance"),
                "Step ③ 向量查询不得包含 Schema 实例文本: " + simQuery);
    }

    @Test
    void locatePagesIgnoresCanonicalBodyAndDisablesReverseMatchForLongQueries() {
        NovelWikiPage mountain = page(1L, "PLACE", "青云山");
        mountain.setCanonical("这里提到了一把断刀，刀脊刻有旧铭。");
        NovelWikiPage longAliasPage = page(2L, "OBJECT", "QA-寒铁长枪-镇北军制式兵器-第十二营遗失旧物-带编号甲乙丙丁戊己庚辛壬癸");
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of(mountain, longAliasPage));
        when(wikiPageService.aliasesByPageIds(any())).thenReturn(Map.of(
                1L, List.of("青云峰"),
                2L, List.of("QA-寒铁长枪-镇北军制式兵器-第十二营遗失旧物-带编号甲乙丙丁戊己庚辛壬癸")));

        // 1) "断刀"只出现在 canonical 正文里，不应命中 "青云山"
        assertTrue(router.locatePages(1L, "断刀").isEmpty(), "locatePages 不得拿 canonical 正文做子串匹配");

        // 2) 短查询（<=30 字）仍支持反向包含匹配（保留 QA- 前缀兼容）
        assertEquals(1, router.locatePages(1L, "寒铁长枪").size(), "短查询应仍支持反向包含匹配");

        // 3) 长查询（>30 字）禁止触发 candidate.contains(needle) 反向包含
        String longSubQuery = "寒铁长枪-镇北军制式兵器-第十二营遗失旧物-带编号甲乙丙丁戊己庚辛";
        assertTrue(longSubQuery.length() > 30);
        assertTrue(router.locatePages(1L, longSubQuery).isEmpty(), "查询长度 > 30 字时不得触发反向包含匹配");
    }

    @Test
    void retrieveSkipsSimilaritySearchWhenCleanedQueryIsBlank() {
        when(wikiPageService.listCanonPages(1L)).thenReturn(List.of());
        String pureSchema = "Your response should be in JSON format.\n"
                + "Here is the JSON Schema instance your output must adhere to:\n"
                + "```{\"type\":\"object\"}```";

        RetrievalRouter.Retrieval retrieval = router.retrieveWithStatus(1L, pureSchema, 4);

        assertTrue(retrieval.evidence().isEmpty());
        assertTrue(!retrieval.similarityDegraded());
        verifyNoInteractions(vectorStore);
    }
}
