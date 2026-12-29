package com.linpj.novel.create.module.creation.agent.support;

import com.linpj.novel.create.module.kb.retrieval.RetrievalRouter;
import com.linpj.novel.create.common.utils.AiKeyProbe;
import com.linpj.novel.create.common.prompt.PromptLibrary;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;
import org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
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

    /** 检索 query 传参键：通过 advisor param 传递纯净检索文本，避免整段 prompt/Schema 噪声污染召回 */
    public static final String RAG_QUERY_PARAM = "rag_query";

    /** 相似度向量检索的最大字符数（超过时截断；Step ① 实体定位仍使用去噪后的完整正文） */
    public static final int MAX_EMBEDDING_QUERY_CHARS = 1000;

    /** BeanOutputConverter.getFormat() 标准起始句 */
    private static final String JSON_FORMAT_MARKER = "Your response should be in JSON format.";

    /** Spring AI JSON Schema 实例说明前缀 */
    private static final String JSON_SCHEMA_MARKER = "Here is the JSON Schema instance your output must adhere to:";

    /** 向量存储 */
    private final VectorStore vectorStore;
    /** 检索Router类 */
    private final RetrievalRouter retrievalRouter;

    /** 本地无 Embedding Key 时可关闭 RAG 检索，避免每次对话都调 embedding 失败（默认开启） */
    @Value("${novel.pipeline.rag.enabled:true}")
    private boolean ragEnabled;

    /** 与 AiKeyProbe 同口径：embedding 未配置（占位/空）时 RAG 必然失败，门面统一关闭 */
    @Value("${spring.ai.openai.embedding.api-key:}")
    private String embeddingApiKey;

    public RagAdvisorFactory(VectorStore vectorStore, RetrievalRouter retrievalRouter) {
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
        // Spring AI 1.1.2 的 RetrievalAugmentationAdvisor.before(...) 仅将 queryTransformers
        // 的输出送往 queryExpander/documentRetriever，queryAugmenter 仍使用原始 Query（不会覆写 userPrompt）
        DocumentRetriever delegate = builder.build();
        return Optional.of(RetrievalAugmentationAdvisor.builder()
                .queryTransformers(query -> transformQuery(query, true))
                .documentRetriever(query -> stripSchemaNoise(query.text()).isBlank()
                        ? List.of()
                        : delegate.retrieve(query))
                .queryAugmenter(RagAdvisorFactory::augmentQuery)
                .build());
    }

    /**
     * M4 检索路由版 advisor：三段式（实体定位→锚点下钻→相似度兜底）取代单纯 kNN。
     * 检索证据带回指 metadata（chunkId/pageId/chapterNum），Critic 引文可回溯正典页。
     *
     * <p>queryTransformers 仅去噪而不截断，确保 Step ① 实体定位可扫描完整正文；
     * Step ③ 相似度兜底由 {@link RetrievalRouter} 独立截断至 {@link #MAX_EMBEDDING_QUERY_CHARS}。
     */
    public Optional<RetrievalAugmentationAdvisor> routedForBook(Long bookId, Integer topK) {
        if (!enabled()) {
            return Optional.empty();
        }
        return Optional.of(RetrievalAugmentationAdvisor.builder()
                .queryTransformers(query -> transformQuery(query, false))
                .documentRetriever(query -> {
                    String cleaned = stripSchemaNoise(query.text());
                    if (cleaned.isBlank()) {
                        return List.of();
                    }
                    return retrievalRouter
                            .retrieve(bookId, cleaned, topK)
                            .stream()
                            .map(RetrievalRouter::toDocument)
                            .toList();
                })
                .queryAugmenter(RagAdvisorFactory::augmentQuery)
                .build());
    }

    /**
     * 检索查询精炼：优先读取 {@link #RAG_QUERY_PARAM}，否则回退 {@code query.text()}；
     * 剥离 JSON Schema 噪声并按需截断至 {@link #MAX_EMBEDDING_QUERY_CHARS}。
     */
    static Query transformQuery(Query query, boolean truncateForEmbedding) {
        Object param = query.context().get(RAG_QUERY_PARAM);
        String source = (param instanceof String s && !s.isBlank()) ? s : query.text();
        String cleaned = stripSchemaNoise(source);
        if (cleaned.isBlank() && source != query.text()) {
            cleaned = stripSchemaNoise(query.text());
        }
        if (cleaned.isBlank()) {
            // Query 构造器强制 Assert.hasText；此处保留原 Query，交由检索器入口拦截纯噪声空白查询
            return query;
        }
        if (truncateForEmbedding) {
            cleaned = truncateForEmbedding(cleaned, MAX_EMBEDDING_QUERY_CHARS);
        }
        if (cleaned.equals(query.text())) {
            return query;
        }
        return query.mutate().text(cleaned).build();
    }

    /**
     * 剥离 Spring AI {@code BeanOutputConverter.getFormat()} 追加的 JSON 格式/Schema 指令与尾随 JSON Schema 围栏。
     */
    public static String stripSchemaNoise(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        int cut = text.length();
        int formatIdx = text.indexOf(JSON_FORMAT_MARKER);
        if (formatIdx >= 0 && formatIdx < cut) {
            cut = formatIdx;
        }
        int schemaIdx = text.indexOf(JSON_SCHEMA_MARKER);
        if (schemaIdx >= 0 && schemaIdx < cut) {
            cut = schemaIdx;
        }
        String stripped = text.substring(0, cut);
        stripped = stripTrailingJsonSchemaFence(stripped);
        return stripped.strip();
    }

    /**
     * 线性时间剥离尾随 JSON Schema 代码围栏，避免未闭合围栏引发正则回溯放大。
     */
    private static String stripTrailingJsonSchemaFence(String text) {
        String trimmed = text.stripTrailing();
        if (!trimmed.endsWith("```")) {
            return text;
        }
        int fenceStart = trimmed.lastIndexOf("```json");
        if (fenceStart < 0) {
            return text;
        }
        int closeStart = trimmed.length() - 3;
        if (closeStart <= fenceStart + 7) {
            return text;
        }
        String inside = trimmed.substring(fenceStart + 7, closeStart);
        // 拒绝跨越正文内其他代码围栏，确保仅剥离最后一个独立的 JSON Schema 围栏
        if (inside.contains("```")) {
            return text;
        }
        String body = inside.strip();
        if (!body.startsWith("{") || !body.endsWith("}")) {
            return text;
        }
        if (body.contains("\"$schema\"") || body.contains("\"properties\"") || body.contains("\"type\"")) {
            return trimmed.substring(0, fenceStart).stripTrailing();
        }
        return text;
    }

    /**
     * 向量检索查询去空白并按最大字符数截断（{@code maxChars <= 0} 时仅去首尾空白）。
     */
    public static String truncateForEmbedding(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        String trimmed = text.strip();
        if (maxChars <= 0 || trimmed.length() <= maxChars) {
            return trimmed;
        }
        int end = maxChars;
        if (Character.isHighSurrogate(trimmed.charAt(end - 1))) {
            end--;
        }
        return trimmed.substring(0, end).strip();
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
