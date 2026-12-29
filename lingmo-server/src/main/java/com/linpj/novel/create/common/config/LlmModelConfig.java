package com.linpj.novel.create.common.config;

import com.linpj.novel.create.common.gateway.ModelBuilders;
import com.linpj.novel.create.module.creation.config.BookChatModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 独立 LLM 模型 Bean 装配：从 {@link VectorStoreConfig} 拆分出来，
 * 避免向量存储配置与对话模型构建职责耦合。
 */
@Configuration
public class LlmModelConfig {

    /** 平台对话模型 API Key */
    @Value("${spring.ai.openai.chat.api-key}")
    private String apikey;

    /** 平台对话模型基础 URL */
    @Value("${spring.ai.openai.chat.base-url}")
    private String baseUrl;

    /** 平台对话模型名称 */
    @Value("${spring.ai.openai.chat.options.model}")
    private String model;

    /** 整书账本专用单次尝试对话模型 */
    @Bean
    public BookChatModel bookChatModel() {
        return new BookChatModel(ModelBuilders.singleAttempt(baseUrl, apikey, model));
    }
}
