package com.linpj.novel.create.common.config;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.BatchingStrategy;

import java.util.ArrayList;
import java.util.List;

/**
 * 向量入库批大小策略：同时约束单批文档数与估算 token 预算。
 *
 * <p>DashScope {@code text-embedding-v4} OpenAI 兼容接口限制单次请求最多 10 条输入；
 * Spring AI 默认 {@code TokenCountBatchingStrategy} 仅按 token 切批，极易触发条数超限（400）。
 * 本策略按字符数保守估算混合中英文 token，并在单篇超预算文档出现时将其独立成批，避免死循环或丢文档。
 */
public class MaxCountTokenBatchingStrategy implements BatchingStrategy {

    /** 默认单批最大文档数（匹配 DashScope text-embedding-v4 上限）。 */
    public static final int DEFAULT_MAX_BATCH_SIZE = 10;

    /** 默认单批最大估算 token 数（混合中英文按字符数保守计）。 */
    public static final int DEFAULT_MAX_BATCH_TOKENS = 6000;

    private final int maxBatchSize;
    private final int maxBatchTokens;

    public MaxCountTokenBatchingStrategy() {
        this(DEFAULT_MAX_BATCH_SIZE, DEFAULT_MAX_BATCH_TOKENS);
    }

    public MaxCountTokenBatchingStrategy(int maxBatchSize, int maxBatchTokens) {
        if (maxBatchSize < 1) {
            throw new IllegalArgumentException("maxBatchSize 必须 >= 1，当前值: " + maxBatchSize);
        }
        if (maxBatchTokens < 1) {
            throw new IllegalArgumentException("maxBatchTokens 必须 >= 1，当前值: " + maxBatchTokens);
        }
        this.maxBatchSize = maxBatchSize;
        this.maxBatchTokens = maxBatchTokens;
    }

    @Override
    public List<List<Document>> batch(List<Document> documents) {
        if (documents == null || documents.isEmpty()) {
            return List.of();
        }
        List<List<Document>> batches = new ArrayList<>();
        List<Document> current = new ArrayList<>();
        int currentTokens = 0;

        for (Document doc : documents) {
            int estimatedTokens = estimateTokens(doc);
            if (estimatedTokens > maxBatchTokens) {
                if (!current.isEmpty()) {
                    batches.add(current);
                    current = new ArrayList<>();
                    currentTokens = 0;
                }
                batches.add(List.of(doc));
                continue;
            }
            if (!current.isEmpty()
                    && (current.size() >= maxBatchSize || currentTokens + estimatedTokens > maxBatchTokens)) {
                batches.add(current);
                current = new ArrayList<>();
                currentTokens = 0;
            }
            current.add(doc);
            currentTokens += estimatedTokens;
        }
        if (!current.isEmpty()) {
            batches.add(current);
        }
        return batches;
    }

    /** 混合中英文保守按字符数估算 token（1 字符 ≈ 1 token），空文本计 0。 */
    private static int estimateTokens(Document doc) {
        String text = doc.getText();
        return text == null ? 0 : text.length();
    }
}
