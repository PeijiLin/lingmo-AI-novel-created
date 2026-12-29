package com.linpj.novel.create.common.config;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import com.linpj.novel.create.module.creation.config.BookChatModel;
import com.linpj.novel.create.common.gateway.ModelBuilders;

/**
 * @author HL
 */
@Configuration
public class VectorStoreConfig {
    /** apikey */
    @Value("${spring.ai.openai.chat.api-key}")
    private String apikey;

    /** 基础URL */
    @Value("${spring.ai.openai.chat.base-url}")
    private String baseUrl;

    /** 模型 */
    @Value("${spring.ai.openai.chat.options.model}")
    private String model;

    /** 向量维度必须与 embedding 模型实际输出一致（options.dimensions 会让网关截断到该维度） */
    @Value("${spring.ai.openai.embedding.options.dimensions:1024}")
    private int embeddingDimensions;

    /** 单批向量化最大文档数（DashScope text-embedding-v4 上限 10） */
    @Value("${novel.kb.embedding.max-batch-size:10}")
    private int embeddingMaxBatchSize;

    /** 单批向量化最大估算 token 数（混合中英文按字符数保守估算） */
    @Value("${novel.kb.embedding.max-batch-tokens:6000}")
    private int embeddingMaxBatchTokens;

    /** 书籍对话模型 */
    @Bean
    public BookChatModel bookChatModel() {
        return new BookChatModel(ModelBuilders.singleAttempt(baseUrl, apikey, model));
    }


    /** pg向量存储 */
    @Bean
    public PgVectorStore pgVectorStore(@Qualifier("novelDataSource") DataSource dataSource,
                                       EmbeddingModel embeddingMode) {
        // pgvector 的 HNSW/IVFFlat 索引维度上限为 2000：配置超限时在启动期给出明确的配置错误，
        // 而不是让建表/建索引在框架深处以晦涩的 SQL 错误崩溃（实测 2048 维即触发）。
        if (embeddingDimensions <= 0 || embeddingDimensions > 2000) {
            throw new IllegalStateException(
                    "spring.ai.openai.embedding.options.dimensions=" + embeddingDimensions
                            + " 超出 pgvector HNSW 索引维度上限 2000，请改用 ≤2000 的维度（如 1024）");
        }
        if (embeddingMaxBatchSize < 1) {
            throw new IllegalStateException(
                    "novel.kb.embedding.max-batch-size=" + embeddingMaxBatchSize + " 必须 >= 1");
        }
        if (embeddingMaxBatchTokens < 1) {
            throw new IllegalStateException(
                    "novel.kb.embedding.max-batch-tokens=" + embeddingMaxBatchTokens + " 必须 >= 1");
        }
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        return PgVectorStore.builder(jdbcTemplate, embeddingMode)
                .dimensions(embeddingDimensions)
                .distanceType(PgVectorStore.PgDistanceType.COSINE_DISTANCE)
                .schemaName("public")
                .indexType(PgVectorStore.PgIndexType.HNSW)
                .initializeSchema(true)
                .batchingStrategy(new MaxCountTokenBatchingStrategy(embeddingMaxBatchSize, embeddingMaxBatchTokens))
                .build();
    }
}
