package com.linpj.novel.create.common.config;

import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/**
 * PGVector 向量存储装配：绑定主业务数据源 {@code novelDataSource} 以共享事务边界。
 *
 * @author HL
 */
@Configuration
public class VectorStoreConfig {
    /** 向量维度必须与 embedding 模型实际输出一致（options.dimensions 会让网关截断到该维度） */
    @Value("${spring.ai.openai.embedding.options.dimensions:1024}")
    private int embeddingDimensions;

    /** 单批向量化最大文档数（DashScope text-embedding-v4 上限 10） */
    @Value("${novel.kb.embedding.max-batch-size:10}")
    private int embeddingMaxBatchSize;

    /** 单批向量化最大估算 token 数（混合中英文按字符数保守估算） */
    @Value("${novel.kb.embedding.max-batch-tokens:6000}")
    private int embeddingMaxBatchTokens;

    /** 是否在启动期自动初始化 vector_store 表结构；默认关闭，由 sql/ 脚本显式管理 DDL；全新空白库首次引导时需置为 {@code initialize-schema: true} */
    @Value("${novel.kb.vector-store.initialize-schema:false}")
    private boolean initializeSchema;

    /** pg向量存储 */
    @Bean
    public VectorStore pgVectorStore(@Qualifier("novelDataSource") DataSource dataSource,
                                     EmbeddingModel embeddingMode,
                                     ObjectProvider<ObservationRegistry> observationRegistryProvider) {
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
        ObservationRegistry observationRegistry = observationRegistryProvider == null
                ? ObservationRegistry.NOOP
                : observationRegistryProvider.getIfUnique(() -> ObservationRegistry.NOOP);
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        return PgVectorStore.builder(jdbcTemplate, embeddingMode)
                .dimensions(embeddingDimensions)
                .distanceType(PgVectorStore.PgDistanceType.COSINE_DISTANCE)
                .schemaName("public")
                .indexType(PgVectorStore.PgIndexType.HNSW)
                .initializeSchema(initializeSchema)
                .observationRegistry(observationRegistry)
                .batchingStrategy(new MaxCountTokenBatchingStrategy(embeddingMaxBatchSize, embeddingMaxBatchTokens))
                .build();
    }
}
