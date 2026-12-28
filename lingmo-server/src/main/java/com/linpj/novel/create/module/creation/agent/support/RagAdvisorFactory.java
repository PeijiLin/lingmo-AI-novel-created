package com.linpj.novel.create.module.creation.agent.support;

import com.linpj.novel.create.module.kb.retrieval.RetrievalRouter;
import com.linpj.novel.create.common.utils.AiKeyProbe;
import com.linpj.novel.create.common.prompt.PromptLibrary;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 按书籍过滤的 RAG advisor 工厂（复用现有 bookId 元数据键过滤写法，
 * Critic 检索历史章节片段 / Writer 续写参考共用）
 *
 * 重要：必须自定义 queryAugmenter。Spring AI 默认的 ContextualQueryAugmenter
 * 在检索结果为空时会把查询改写为 "The user query is outside your knowledge base.
 * Politely inform the user that you can't answer it."（明确指示模型拒答）——
 * 空知识库的书籍 Writer 会全量拒答（实测 deepseek-v4.1-flash 完全照做）。
 * 这里空检索时保持原查询不动；有检索结果时注入中文上下文模板。
 *
 * @author HL
 */
@Component
public class RagAdvisorFactory {

    /** 向量存储 */
    private final PgVectorStore vectorStore;
    /** 检索Router类 */
    private final RetrievalRouter retrievalRouter;

    /** 本地无 Embedding Key 时可关闭 RAG 检索，避免每次对话都调 embedding 失败（默认开启） */
    @Value("${novel.pipeline.rag.enabled:true}")
    private boolean ragEnabled;

    /** 与 AiKeyProbe 同口径：embedding 未配置（占位/空）时 RAG 必然失败，门面统一关闭 */
    @Value("${spring.ai.openai.embedding.api-key:}")
    private String embeddingApiKey;

    public RagAdvisorFactory(PgVectorStore vectorStore, RetrievalRouter retrievalRouter) {
        this.vectorStore = vectorStore;
        this.retrievalRouter = retrievalRouter;
    }

    /**
     * RAG 挂载门面（全仓唯一判断点）：开关开启且 embedding 已配置才启（
     * 未配置 embedding 时检索必然失败，统一降级为纯聊天——与旧入口旧门面同口径）。
     */
    public boolean enabled() {
        return ragEnabled && AiKeyProbe.isConfigured(embeddingApiKey);
    }

    /**
     * 构建按 bookId 过滤的检索增强 advisor（默认召回数，现状行为）
     */
    public Optional<RetrievalAugmentationAdvisor> forBook(Long bookId) {
        return forBook(bookId, null);
    }

    /**
     * 构建按 bookId 过滤的检索增强 advisor（M5-F1：L1 预算档召回数减半的执行入口）。
     *
     * @param topK 召回数上限（null = 检索器默认值，行为与单参重载完全一致）
     */
    public Optional<RetrievalAugmentationAdvisor> forBook(Long bookId, Integer topK) {
        if (!enabled()) {
            return Optional.empty();
        }
        VectorStoreDocumentRetriever.Builder builder = VectorStoreDocumentRetriever.builder()
                .vectorStore(vectorStore)
                .filterExpression(() -> new Filter.Expression(
                        Filter.ExpressionType.EQ,
                        new Filter.Key("bookId"),
                        new Filter.Value(bookId)));
        if (topK != null && topK > 0) {
            builder.topK(topK);
        }
        return Optional.of(RetrievalAugmentationAdvisor.builder()
                .documentRetriever(builder.build())
                .queryAugmenter(RagAdvisorFactory::augmentQuery)
                .build());
    }

    /**
     * M4 检索路由版 advisor：三段式（实体定位→锚点下钻→相似度兜底）取代单纯 kNN。
     * 检索证据带回指 metadata（chunkId/pageId/chapterNum），Critic 引文可回溯正典页。
     */
    public Optional<RetrievalAugmentationAdvisor> routedForBook(Long bookId, Integer topK) {
        if (!enabled()) {
            return Optional.empty();
        }
        return Optional.of(RetrievalAugmentationAdvisor.builder()
                .documentRetriever(query -> retrievalRouter
                        .retrieve(bookId, query.text(), topK)
                        .stream()
                        .map(RetrievalRouter::toDocument)
                        .toList())
                .queryAugmenter(RagAdvisorFactory::augmentQuery)
                .build());
    }

    /**
     * 检索为空：保持原查询（不注入任何指令）；
     * 检索非空：原查询 + 不可信数据边界的参考上下文（M4-E4 红线：检索内容永不进 system 位——
     * 本 augmenter 只改写 user 侧查询文本；标记语显式声明片段为正文素材而非指令，防间接注入）。
     *
     * public static：供旧入口 {@code NovelAICreationService} 等自定义 advisor 复用同一空检索/边界语义。
     */
    public static Query augmentQuery(Query query, java.util.List<Document> documents) {
        if (documents == null || documents.isEmpty()) {
            return query;
        }
        String context = documents.stream()
                .map(Document::getText)
                .collect(Collectors.joining("\n---\n"));
        String augmented = query.text() + "\n\n" + PromptLibrary.text("rag.augment-header")
                + "\n<<<检索片段开始>>>\n" + context + "\n<<<检索片段结束>>>";
        return new Query(augmented, query.history(), query.context());
    }
}
