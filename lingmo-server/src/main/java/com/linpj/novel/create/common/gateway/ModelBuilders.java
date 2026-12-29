package com.linpj.novel.create.common.gateway;

import com.linpj.novel.create.module.creation.config.BookChatModel;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * ChatModel 构建单点（工程化收敛 J-3）：收编全仓 OpenAiChatModel 构建，通道语义矩阵显式化：
 * <ul>
 *   <li>{@link #openAiDefault}：平台默认通道（PIPELINE / 异源 Critic 非候选）——Spring AI 默认 RetryTemplate，
 *       复用 {@link LlmHttpClients} 共享 HttpClient 与默认 90s 读超时；</li>
 *   <li>{@link #singleAttempt}：单次尝试通道（BOOK_LEDGER / Critic 候选）——委托 {@link BookChatModel}
 *       （共享 JDK HttpClient、120s 读超时、maxAttempts=1、保留上游状态/响应头）。</li>
 * </ul>
 *
 * <p>本类只负责「怎么建 ChatModel」；「建哪个通道/哪个模型」的选择语义
 * （UserModelResolver 用户自配解析、Critic 异源决策）留调用方。
 *
 * @author HL
 */
public final class ModelBuilders {

    private ModelBuilders() {
    }

    /** 平台默认通道：默认重试语义，统一绑定共享 HttpClient 与默认读超时。 */
    public static ChatModel openAiDefault(String baseUrl, String apiKey, String model) {
        OpenAiApi api = OpenAiApi.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .restClientBuilder(RestClient.builder()
                        .requestFactory(LlmHttpClients.requestFactory(LlmHttpClients.DEFAULT_PIPELINE_READ_TIMEOUT)))
                .webClientBuilder(WebClient.builder()
                        .clientConnector(LlmHttpClients.clientConnector(LlmHttpClients.DEFAULT_PIPELINE_READ_TIMEOUT)))
                .build();
        return OpenAiChatModel.builder()
                .openAiApi(api)
                .defaultOptions(OpenAiChatOptions.builder().model(model).build())
                .build();
    }

    /** 单次尝试通道：整书账本/候选冻结语义（保留上游状态与响应头）。 */
    public static ChatModel singleAttempt(String baseUrl, String apiKey, String model) {
        return BookChatModel.create(baseUrl, apiKey, model);
    }
}