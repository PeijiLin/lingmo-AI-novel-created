package com.linpj.novel.create.common.config;

import com.linpj.novel.create.common.config.properties.LlmHttpTimeoutProperties;
import com.linpj.novel.create.common.gateway.CriticChatModel;
import com.linpj.novel.create.common.gateway.LlmHttpClients;
import com.linpj.novel.create.common.gateway.ModelBuilders;
import com.linpj.novel.create.module.creation.config.BookChatModel;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.boot.web.reactive.function.client.WebClientCustomizer;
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

    /** 整书账本专用单次尝试对话模型（120s 读超时 + 可观测注册表） */
    @Bean
    public BookChatModel bookChatModel(ObjectProvider<LlmHttpTimeoutProperties> timeoutsProvider,
                                       ObjectProvider<ObservationRegistry> observationRegistryProvider) {
        LlmHttpTimeoutProperties timeouts = resolveTimeouts(timeoutsProvider);
        ObservationRegistry registry = resolveObservationRegistry(observationRegistryProvider);
        return new BookChatModel(ModelBuilders.singleAttempt(
                baseUrl, apikey, model, timeouts.getConnectTimeout(), timeouts.getBookLedgerReadTimeout(), registry));
    }

    /** Critic 独立 60s 通道对话模型（包装为 CriticChatModel，避免新增第二个裸 ChatModel bean 引发歧义） */
    @Bean("criticDefaultChatModel")
    public CriticChatModel criticDefaultChatModel(ObjectProvider<LlmHttpTimeoutProperties> timeoutsProvider,
                                                  ObjectProvider<ObservationRegistry> observationRegistryProvider) {
        LlmHttpTimeoutProperties timeouts = resolveTimeouts(timeoutsProvider);
        ObservationRegistry registry = resolveObservationRegistry(observationRegistryProvider);
        return new CriticChatModel(ModelBuilders.openAiDefault(
                baseUrl, apikey, model, timeouts.getConnectTimeout(), timeouts.getCriticReadTimeout(), registry));
    }

    /** 为自动装配的 RestClient.Builder（含 openAiChatModel）统一绑定共享 HttpClient 与 PIPELINE 读超时 */
    @Bean
    public RestClientCustomizer llmRestClientCustomizer(ObjectProvider<LlmHttpTimeoutProperties> timeoutsProvider) {
        LlmHttpTimeoutProperties timeouts = resolveTimeouts(timeoutsProvider);
        return builder -> builder.requestFactory(
                LlmHttpClients.requestFactory(timeouts.getConnectTimeout(), timeouts.getPipelineReadTimeout()));
    }

    /** 为自动装配的 WebClient.Builder（含 openAiChatModel 流式通道）统一绑定共享 HttpClient 与 PIPELINE 读超时 */
    @Bean
    public WebClientCustomizer llmWebClientCustomizer(ObjectProvider<LlmHttpTimeoutProperties> timeoutsProvider) {
        LlmHttpTimeoutProperties timeouts = resolveTimeouts(timeoutsProvider);
        return builder -> builder.clientConnector(
                LlmHttpClients.clientConnector(timeouts.getConnectTimeout(), timeouts.getPipelineReadTimeout()));
    }

    private static LlmHttpTimeoutProperties resolveTimeouts(ObjectProvider<LlmHttpTimeoutProperties> provider) {
        return provider == null ? new LlmHttpTimeoutProperties() : provider.getIfUnique(LlmHttpTimeoutProperties::new);
    }

    private static ObservationRegistry resolveObservationRegistry(ObjectProvider<ObservationRegistry> provider) {
        return provider == null ? ObservationRegistry.NOOP : provider.getIfUnique(() -> ObservationRegistry.NOOP);
    }
}
