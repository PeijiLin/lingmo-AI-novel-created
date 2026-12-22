package com.linpj.novel.create.common.config;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import com.linpj.novel.create.module.creation.config.BookChatModel;

/**
 * @author HL
 */
@Configuration
public class VectorStoreConfig {
    @Value("${spring.ai.openai.chat.api-key}")
    private String apikey;

    @Value("${spring.ai.openai.chat.base-url}")
    private String baseUrl;

    @Value("${spring.ai.openai.chat.options.model}")
    private String model;

    /** 向量维度必须与 embedding 模型实际输出一致（options.dimensions 会让网关截断到该维度） */
    @Value("${spring.ai.openai.embedding.options.dimensions:1024}")
    private int embeddingDimensions;

    @Bean
    public ChatModel chatModel() {
        OpenAiChatOptions openAiChatOptions = new OpenAiChatOptions();
        openAiChatOptions.setModel(model);
        return OpenAiChatModel.builder()
                .openAiApi(OpenAiApi.builder()
                        .baseUrl(baseUrl)
                        .apiKey(apikey)
                        .build())
                .defaultOptions(openAiChatOptions).build();
    }

    @Bean
    public BookChatModel bookChatModel() {
        return new BookChatModel(BookChatModel.create(baseUrl, apikey, model));
    }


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
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        return PgVectorStore.builder(jdbcTemplate, embeddingMode)
                .dimensions(embeddingDimensions)
                .distanceType(PgVectorStore.PgDistanceType.COSINE_DISTANCE)
                .schemaName("public")
                .indexType(PgVectorStore.PgIndexType.HNSW)
                .initializeSchema(true)
                .build();
    }
}
