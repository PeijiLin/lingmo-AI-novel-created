package com.linpj.novel.create.module.kb.retrieval;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.module.kb.pojo.NovelRagChunk;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
import com.linpj.novel.create.module.creation.agent.support.RagAdvisorFactory;
import com.linpj.novel.create.module.creation.mapper.BookSettlementMapper;
import com.linpj.novel.create.module.kb.mapper.NovelRagChunkMapper;
import com.linpj.novel.create.module.kb.ingest.EmbeddingAuthFailures;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 检索路由（v2.0 设计 §6.6 / WIKI_RAG_UNIFIED_PLAN §4：三段式主路径）
 *
 * <p>① 实体定位：书内别名精确匹配查询文本（纯 SQL，零 embedding 成本）；
 * <p>② 锚点下钻：命中页的 SETTING 块直接从 novel_rag_chunk 取（确定性取数，不走相似度）；
 * <p>③ 相似度兜底：bookId 过滤 + kNN 补充（永不跨书；已返回的 chunkId 不重复）。
 *
 * <p>权威分层（ADR-2）：SETTING（正典页）证据优先于 CHAPTER/REFERENCE（派生/素材）；
 * 全库相似度从"主路径"降级为"兜底"。
 *
 * @author HL
 */
@Service
public class RetrievalRouter {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(RetrievalRouter.class);

    /** topK 服务层钳制上限：调用方（控制器透传）传超大值也不放大下钻/相似度通道 */
    static final int MAX_TOPK = 50;

    /** 反向包含匹配（candidate.contains(needle)）允许的最大查询长度，超过则仅做正向匹配防长文误撞 */
    static final int MAX_REVERSE_MATCH_QUERY_CHARS = 30;

    /** 检索证据（统一带回指字段：chunkId 必有，pageId/anchorId/chapterNum 按来源） */
    public record Evidence(Long chunkId, Long pageId, Long anchorId, Integer chapterNum,
                           String kind, String content, Double score) {

        /** metadata */
        Map<String, Object> metadata() {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("chunkId", chunkId);
            if (pageId != null) {
                meta.put("pageId", pageId);
            }
            if (anchorId != null) {
                meta.put("anchorId", anchorId);
            }
            if (chapterNum != null) {
                meta.put("chapterNum", chapterNum);
            }
            meta.put("kind", kind);
            return meta;
        }

        /** 转换为文档 */
        Document toDocument() {
            return new Document(content, metadata());
        }
    }

    /** 证据 → Document（供 RagAdvisorFactory 检索器适配；包外可用） */
    public static Document toDocument(Evidence evidence) {
        return evidence.toDocument();
    }

    /** Wiki页面服务 */
    private final WikiPageService wikiPageService;
    /** 块映射器 */
    private final NovelRagChunkMapper chunkMapper;
    /** 向量存储 */
    private final PgVectorStore vectorStore;
    /** 结算 */
    private final BookSettlementMapper settlements;
    /** 书级警告独立短事务模板（单测无事务管理器时为 null，直接执行） */
    private final TransactionTemplate requiresNewTx;

    /** 是否RAG启用 */
    @Value("${novel.pipeline.rag.enabled:true}")
    private boolean ragEnabled;

    public RetrievalRouter(WikiPageService wikiPageService,
                           NovelRagChunkMapper chunkMapper,
                           PgVectorStore vectorStore,
                           BookSettlementMapper settlements) {
        this(wikiPageService, chunkMapper, vectorStore, settlements, null);
    }

    @Autowired
    public RetrievalRouter(WikiPageService wikiPageService,
                           NovelRagChunkMapper chunkMapper,
                           PgVectorStore vectorStore,
                           BookSettlementMapper settlements,
                           ObjectProvider<PlatformTransactionManager> txManagerProvider) {
        this.wikiPageService = wikiPageService;
        this.chunkMapper = chunkMapper;
        this.vectorStore = vectorStore;
        this.settlements = settlements;
        PlatformTransactionManager txManager = txManagerProvider == null ? null : txManagerProvider.getIfAvailable();
        if (txManager == null) {
            this.requiresNewTx = null;
        } else {
            TransactionTemplate template = new TransactionTemplate(txManager);
            template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.requiresNewTx = template;
        }
    }

    /**
     * 三段式检索主入口。
     *
     * @param query 查询文本（大纲/正文/用户输入；含实体名即可命中步骤①）
     * @param topK  召回上限（含①②结果计入总额；null=默认 4）
     */
    public List<Evidence> retrieve(Long bookId, String query, Integer topK) {
        return retrieveWithStatus(bookId, query, topK).evidence();
    }

    /** 检索记录类 */
    public record Retrieval(List<Evidence> evidence, List<Long> locatedPageIds, boolean similarityDegraded) {}

    // 不挂 @Transactional：相似度兜底会触发外部 Embedding HTTP，避免长占数据库连接；
    // 仅书级警告的写入/清除通过 requiresNewTx 独立短事务提交。
    public Retrieval retrieveWithStatus(Long bookId, String query, Integer topK) {
        if (bookId == null || query == null || query.isBlank()) {
            return new Retrieval(List.of(), List.of(), false);
        }
        int limit = topK == null || topK <= 0 ? 4 : Math.min(topK, MAX_TOPK);
        List<Evidence> result = new ArrayList<>();
        Set<Long> seenChunkIds = new LinkedHashSet<>();

        // ① 实体定位 + ② 锚点下钻（确定性：别名命中页 → SETTING 块一次 IN 查完并在 SQL 层 LIMIT）
        var located = locatePages(bookId, query);
        var pageIds = located.stream().map(NovelWikiPage::getId).toList();
        if (!pageIds.isEmpty()) {
            for (NovelRagChunk chunk : chunkMapper.selectList(new LambdaQueryWrapper<NovelRagChunk>()
                            .in(NovelRagChunk::getPageId, pageIds)
                            .eq(NovelRagChunk::getChunkType, "SETTING")
                            .eq(NovelRagChunk::getStatus, "READY")
                            .orderByAsc(NovelRagChunk::getPageId)
                            .orderByAsc(NovelRagChunk::getSeq)
                            .last("LIMIT " + limit))) {
                if (result.size() >= limit) {
                    break;
                }
                if (seenChunkIds.add(chunk.getId())) {
                    result.add(new Evidence(chunk.getId(), chunk.getPageId(), chunk.getAnchorId(),
                            chunk.getChapterNum(), chunk.getChunkType(), chunk.getContent(), null));
                }
            }
        }
        if (result.size() >= limit) {
            return new Retrieval(result, pageIds, false);
        }

        // ③ 相似度兜底（bookId 过滤；同书 SETTING 块与①②同权重自然召回）
        // 向量查询独立剥离 JSON Schema 噪声并截断，确保 Step ① 已扫描完整正文的同时不污染 Embedding
        String similarityQuery = RagAdvisorFactory.truncateForEmbedding(
                RagAdvisorFactory.stripSchemaNoise(query),
                RagAdvisorFactory.MAX_EMBEDDING_QUERY_CHARS);
        if (similarityQuery.isBlank()) {
            return new Retrieval(result, pageIds, false);
        }
        // Embedding 鉴权失败冷却：书级警告在冷却窗内时跳过兜底——Spring AI 对 401 的
        // 重试退避是分钟级的，不跳过会让每轮检索都先烧数分钟；窗外放行一次探针自愈。
        if (ragEnabled && similarityCoolingDown(bookId)) {
            return new Retrieval(result, pageIds, true);
        }
        if (ragEnabled) {
            try {
                SearchRequest request = SearchRequest.builder()
                        .query(similarityQuery)
                        .topK(limit)
                        .filterExpression(new Filter.Expression(
                                Filter.ExpressionType.EQ,
                                new Filter.Key("bookId"),
                                new Filter.Value(bookId)))
                        .build();
                for (Document doc : vectorStore.similaritySearch(request)) {
                    Long chunkId = longOf(doc.getMetadata().get("chunkId"));
                    if (chunkId != null && seenChunkIds.add(chunkId) && result.size() < limit) {
                        result.add(new Evidence(chunkId,
                                longOf(doc.getMetadata().get("pageId")),
                                longOf(doc.getMetadata().get("anchorId")),
                                intOf(doc.getMetadata().get("chapterNum")),
                                strOf(doc.getMetadata().get("kind")),
                                doc.getText(),
                                doc.getScore()));
                    }
                }
                clearRagWarningQuietly(bookId);
            } catch (Exception e) {
                // 兜底通道故障：①②的确定性结果照常返回（正典证据不受影响）
                log.warn("相似度兜底检索失败（保留①②正典证据）: bookId={}, error={}", bookId, e.getMessage());
                if (EmbeddingAuthFailures.isAuthFailure(e)) {
                    markRagWarningQuietly(bookId);
                }
                return new Retrieval(result, pageIds, true);
            }
        }
        return new Retrieval(result, pageIds, false);
    }

    /** Embedding 鉴权失败冷却窗：窗内跳过相似度兜底直接降级，窗外放行探针（Key 修复后自愈）。 */
    private static final java.time.Duration AUTH_WARNING_COOLDOWN = java.time.Duration.ofMinutes(10);

    /** 相似度CoolingDown */
    private boolean similarityCoolingDown(Long bookId) {
        if (settlements == null || bookId == null) {
            return false;
        }
        try {
            var warning = settlements.ragWarning(bookId);
            return warning != null
                    && EmbeddingAuthFailures.CODE.equals(warning.code())
                    && warning.at() != null
                    && warning.at().isAfter(Instant.now().minus(AUTH_WARNING_COOLDOWN));
        } catch (RuntimeException e) {
            log.warn("书级 RAG 警告读取失败（不影响检索）: bookId={}, error={}", bookId, e.getMessage());
            return false;
        }
    }

    /** 书级警告登记/清除失败不影响检索主流程（下一次检索/回灌成功会重新对齐）。 */
    private void markRagWarningQuietly(Long bookId) {
        if (settlements == null || bookId == null) {
            return;
        }
        try {
            runInRequiresNew(() -> settlements.markRagWarning(
                    bookId, EmbeddingAuthFailures.CODE, EmbeddingAuthFailures.MESSAGE, Instant.now()));
        } catch (RuntimeException e) {
            log.warn("书级 RAG 警告登记失败（不影响检索）: bookId={}, error={}", bookId, e.getMessage());
        }
    }

    /** 清空RAG警告 */
    private void clearRagWarningQuietly(Long bookId) {
        if (settlements == null || bookId == null) {
            return;
        }
        try {
            runInRequiresNew(() -> settlements.clearRagWarning(bookId));
        } catch (RuntimeException e) {
            log.warn("书级 RAG 警告清除失败（不影响检索）: bookId={}, error={}", bookId, e.getMessage());
        }
    }

    /** 在 REQUIRES_NEW 独立短事务中执行警告写操作；单测无事务管理器时直接执行。 */
    private void runInRequiresNew(Runnable action) {
        if (requiresNewTx == null) {
            action.run();
            return;
        }
        requiresNewTx.executeWithoutResult(status -> action.run());
    }

    /**
     * ① 实体定位：别名/标题在查询中的出现（子串匹配，不拿 canonical 正文参与匹配防误报），
     * 并仅对短查询（2~30 字）接受被长候选词反向包含的情形（带 QA- 前缀的命名等）。
     */
    List<NovelWikiPage> locatePages(Long bookId, String query) {
        String cleaned = RagAdvisorFactory.stripSchemaNoise(query);
        if (cleaned.isBlank()) {
            return List.of();
        }
        List<NovelWikiPage> pages = wikiPageService.listCanonPages(bookId);
        if (pages == null || pages.isEmpty()) {
            return List.of();
        }
        String haystack = cleaned.replace("\n", "");
        String needle = haystack.strip();
        boolean allowReverseMatch = needle.length() >= 2 && needle.length() <= MAX_REVERSE_MATCH_QUERY_CHARS;
        // 别名一次批量 IN 查询（旧实现逐页 aliasesOf 是每页一次查询，Writer/Critic 每次调用都付）
        var aliasesByPage = wikiPageService.aliasesByPageIds(
                pages.stream().map(NovelWikiPage::getId).toList());
        List<NovelWikiPage> located = new ArrayList<>();
        for (NovelWikiPage page : pages) {
            var candidates = new LinkedHashSet<String>();
            var aliases = aliasesByPage == null ? null : aliasesByPage.get(page.getId());
            if (aliases != null) {
                candidates.addAll(aliases);
            }
            candidates.add(page.getTitle());
            for (String candidate : candidates) {
                if (candidate != null && candidate.length() >= 2
                        && (haystack.contains(candidate)
                        || (allowReverseMatch && candidate.contains(needle)))) {
                    located.add(page);
                    break;
                }
            }
        }
        return located;
    }

    /** 长整数 */
    private static Long longOf(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value instanceof String s) {
            try {
                return Long.valueOf(s.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /** 整数 */
    private static Integer intOf(Object value) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        if (value instanceof String s) {
            try {
                return Integer.valueOf(s.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /** str */
    private static String strOf(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
