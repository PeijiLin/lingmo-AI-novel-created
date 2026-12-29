package com.linpj.novel.create.module.creation.config;

import com.linpj.novel.create.common.gateway.LlmHttpClients;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.web.client.DefaultResponseErrorHandler;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;

/** The whole-book ledger owns retry policy and needs the original provider status and headers. */
public record BookChatModel(ChatModel model) {
    /** 创建（默认 120s 读超时与 NOOP ObservationRegistry） */
    public static ChatModel create(String baseUrl, String apiKey, String model) {
        return create(baseUrl, apiKey, model, Duration.ofSeconds(120), ObservationRegistry.NOOP);
    }

    /** 创建（默认 NOOP ObservationRegistry） */
    public static ChatModel create(String baseUrl, String apiKey, String model, Duration readTimeout) {
        return create(baseUrl, apiKey, model, readTimeout, ObservationRegistry.NOOP);
    }

    /** 创建（默认 10s 建连超时，透传读超时与 ObservationRegistry，null registry 回落 NOOP） */
    public static ChatModel create(String baseUrl, String apiKey, String model,
                                   Duration readTimeout, ObservationRegistry observationRegistry) {
        return create(baseUrl, apiKey, model, LlmHttpClients.DEFAULT_CONNECT_TIMEOUT, readTimeout, observationRegistry);
    }

    /** 创建（透传建连超时、读超时与 ObservationRegistry，null registry 回落 NOOP） */
    public static ChatModel create(String baseUrl, String apiKey, String model,
                                   Duration connectTimeout, Duration readTimeout,
                                   ObservationRegistry observationRegistry) {
        ObservationRegistry registry = observationRegistry == null ? ObservationRegistry.NOOP : observationRegistry;
        // 复用 JVM 共享 HttpClient（按建连超时复用），避免每次创建 ChatModel 泄漏 selector 线程与连接池
        var api = OpenAiApi.builder().baseUrl(baseUrl).apiKey(apiKey)
                .restClientBuilder(RestClient.builder()
                        .requestFactory(LlmHttpClients.requestFactory(connectTimeout, readTimeout)))
                .webClientBuilder(WebClient.builder()
                        .clientConnector(LlmHttpClients.clientConnector(connectTimeout, readTimeout)))
                .responseErrorHandler(new DefaultResponseErrorHandler()).build();
        return OpenAiChatModel.builder().openAiApi(api)
                .defaultOptions(OpenAiChatOptions.builder().model(model).internalToolExecutionEnabled(false).build())
                .retryTemplate(RetryTemplate.builder().maxAttempts(1).build())
                .observationRegistry(registry)
                .build();
    }
}
